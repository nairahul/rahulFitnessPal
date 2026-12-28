package com.personal.fitcoach.domain.sync

import com.personal.fitcoach.domain.SourceId

/**
 * Applies one [SourceBatch] to the store.
 *
 * Rules:
 * - Upsert on the key (source, sourceId); an update keeps the activity id, so route points,
 *   samples and user notes stay attached.
 * - A Health Connect activity that is a duplicate of a Samsung Health activity is not stored.
 * - A Samsung Health activity removes its Health Connect duplicates (the note moves over when
 *   the Samsung activity has no note yet).
 * - Records the source reports as deleted are removed.
 */
class SyncImporter(private val store: FitnessStore) {

    suspend fun apply(source: SourceId, batch: SourceBatch): ApplyCounts {
        var added = 0
        var updated = 0
        var removed = 0

        val key = source.key
        val byKey = HashMap<Pair<String, String>, ActivityHeader>()
        for (header in store.activityHeaders()) {
            byKey[header.source to header.sourceId] = header
        }

        if (batch.deletedSourceIds.isNotEmpty()) {
            removed += store.deleteSourceIds(key, batch.deletedSourceIds)
            val gone = batch.deletedSourceIds.toSet()
            byKey.keys
                .filter { it.first == key && it.second in gone }
                .forEach { byKey.remove(it) }
        }

        for (activity in batch.activities) {
            val existing = byKey[key to activity.sourceId]
            val duplicateIds = mutableListOf<Long>()

            if (source == SourceId.SAMSUNG_HEALTH) {
                val duplicates = byKey.values.filter { other ->
                    other.source != key &&
                        other.type == activity.type &&
                        ActivityDedup.isDuplicate(activity.start, activity.end, other.start, other.end)
                }
                for (dup in duplicates) {
                    duplicateIds += dup.id
                    byKey.remove(dup.source to dup.sourceId)
                }
            } else if (byKey.values.any { other ->
                    other.source == SourceId.SAMSUNG_HEALTH.key &&
                        other.type == activity.type &&
                        ActivityDedup.isDuplicate(activity.start, activity.end, other.start, other.end)
                }
            ) {
                // A Samsung Health activity already covers this one; keep the Samsung one.
                continue
            }

            val saved = store.saveActivity(activity, existing?.id, duplicateIds)
            if (saved.added) added++ else updated++
            removed += duplicateIds.size
            byKey[key to activity.sourceId] =
                ActivityHeader(saved.id, key, activity.sourceId, activity.type, activity.start, activity.end)
        }

        if (batch.sleep.isNotEmpty()) store.saveSleep(batch.sleep)
        if (batch.spo2.isNotEmpty()) store.saveSpo2(batch.spo2)
        for (patch in batch.daily) store.applyDailyPatch(patch)

        return ApplyCounts(added = added, updated = updated, removed = removed)
    }
}
