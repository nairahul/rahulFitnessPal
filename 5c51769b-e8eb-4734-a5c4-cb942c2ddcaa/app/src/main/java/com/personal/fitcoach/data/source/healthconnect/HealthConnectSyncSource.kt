package com.personal.fitcoach.data.source.healthconnect

import android.app.Activity
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.sync.IncomingActivity
import com.personal.fitcoach.domain.sync.IncomingSleep
import com.personal.fitcoach.domain.sync.IncomingSpo2
import com.personal.fitcoach.domain.sync.RecordParsers
import com.personal.fitcoach.domain.sync.SourceAccess
import com.personal.fitcoach.domain.sync.SourceBatch
import com.personal.fitcoach.domain.sync.SyncSource
import com.personal.fitcoach.domain.sync.SyncState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/**
 * Health Connect side of the sync (fallback source).
 *
 * Syncs Exercise, Sleep, Blood oxygen and Resting heart rate. Change reading uses
 * getChangesToken/getChanges; when the token is missing, expired or fails, it re-reads the
 * window from 30 days before the last successful sync instead.
 */
@Singleton
class HealthConnectSyncSource @Inject constructor(
    @ApplicationContext private val context: Context
) : SyncSource {

    override val id: SourceId = SourceId.HEALTH_CONNECT

    private val neededPermissions = setOf(
        READ_EXERCISE, READ_SLEEP, READ_OXYGEN_SATURATION, READ_RESTING_HEART_RATE
    )

    // ------------------------------------------------------------ permissions

    override suspend fun ensureAccess(
        activity: Activity?,
        requestHealthConnect: suspend (Set<String>) -> Set<String>
    ): SourceAccess {
        when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> Unit
            HealthConnectClient.SDK_UNAVAILABLE ->
                return SourceAccess(emptySet(), "Health Connect is not available on this phone")
            else -> return SourceAccess(emptySet(), "Health Connect needs an update")
        }

        val client = try {
            HealthConnectClient.getOrCreate(context)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return SourceAccess(emptySet(), t.message ?: t.javaClass.simpleName)
        }

        var granted: Set<String> = try {
            client.permissionController.getGrantedPermissions()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return SourceAccess(emptySet(), t.message ?: t.javaClass.simpleName)
        }

        val missing = neededPermissions - granted
        if (missing.isNotEmpty()) {
            try {
                requestHealthConnect(missing)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Fall through: the permission check below reports the real state.
            }
            granted = try {
                client.permissionController.getGrantedPermissions()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                return SourceAccess(emptySet(), t.message ?: t.javaClass.simpleName)
            }
        }

        val grantedKeys = syncKeysFor(granted)
        val refused = neededPermissions - granted
        val warning = when {
            grantedKeys.isEmpty() -> "Permission refused for all sync data types"
            refused.isNotEmpty() -> "Permission refused: " + refused.joinToString { permissionLabel(it) }
            else -> null
        }
        return SourceAccess(grantedKeys = grantedKeys, warning = warning)
    }

    // ------------------------------------------------------------ history windows

    override suspend fun readWindow(startDate: LocalDate, endExclusive: LocalDate): SourceBatch {
        val client = HealthConnectClient.getOrCreate(context)
        val keys = syncKeysFor(client.permissionController.getGrantedPermissions())
        if (keys.isEmpty()) return SourceBatch()
        val zone = ZoneId.systemDefault()
        val start = startDate.atStartOfDay(zone).toInstant()
        val now = Instant.now()
        var end = endExclusive.atStartOfDay(zone).toInstant()
        if (end.isAfter(now)) end = now
        if (!start.isBefore(end)) return SourceBatch()
        return readRange(client, TimeRangeFilter.between(start, end), keys, zone)
    }

    // ------------------------------------------------------------ incremental

    override suspend fun finishHistory(): String? {
        val client = HealthConnectClient.getOrCreate(context)
        val types = recordTypesFor(client.permissionController.getGrantedPermissions())
        if (types.isEmpty()) return null
        return try {
            client.getChangesToken(
                ChangesTokenRequest(recordTypes = types, dataOriginFilters = emptySet())
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun readIncremental(
        state: SyncState,
        fromDate: LocalDate,
        endExclusive: LocalDate
    ): SourceBatch {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val types = recordTypesFor(granted)
        val keys = syncKeysFor(granted)
        if (types.isEmpty() || keys.isEmpty()) return SourceBatch()
        val zone = ZoneId.systemDefault()

        val token = state.changesToken
        var failure: String? = null
        if (token != null) {
            try {
                val batch = readChanges(client, token, keys, zone)
                if (batch != null) return batch
                failure = "changes token expired"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failure = t.message ?: t.javaClass.simpleName
            }
        }

        // Fallback: re-read from 30 days before the last successful sync.
        val start = fromDate.atStartOfDay(zone).toInstant()
        val now = Instant.now()
        var end = endExclusive.atStartOfDay(zone).toInstant()
        if (end.isAfter(now)) end = now
        val window = if (start.isBefore(end)) {
            readRange(client, TimeRangeFilter.between(start, end), keys, zone)
        } else {
            SourceBatch()
        }
        val newToken = try {
            client.getChangesToken(ChangesTokenRequest(recordTypes = types, dataOriginFilters = emptySet()))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            failure = listOfNotNull(failure, "could not create a changes token (${t.message ?: t.javaClass.simpleName})")
                .joinToString("; ")
            null
        }
        return window.copy(
            newChangesToken = newToken ?: state.changesToken,
            warning = failure?.let { "Change reading not used, re-read done instead ($it)" }
        )
    }

    /** Returns null when the token expired and the caller must fall back to a window re-read. */
    private suspend fun readChanges(
        client: HealthConnectClient,
        token: String,
        keys: Set<String>,
        zone: ZoneId
    ): SourceBatch? {
        val result = RangeData()
        var current = token
        var pages = 0
        var hasMore: Boolean
        do {
            val response = client.getChanges(current)
            if (response.changesTokenExpired) return null
            for (change in response.changes) {
                when (change) {
                    is UpsertionChange -> handleUpsert(change.record, keys, result, zone)
                    is DeletionChange -> {
                        val id = change.recordId
                        if (id.isNotBlank()) result.deletedSourceIds += id
                    }
                }
            }
            hasMore = response.hasMore
            current = response.nextChangesToken
            pages++
        } while (hasMore && pages < MAX_CHANGE_PAGES)
        return result.toBatch().copy(newChangesToken = current)
    }

    private fun handleUpsert(record: Record, keys: Set<String>, result: RangeData, zone: ZoneId) {
        when (record) {
            is ExerciseSessionRecord -> if ("exercise" in keys) {
                result.recordCount++
                RecordParsers.healthConnectActivity(HealthConnectJson.recordToJson(record))
                    ?.let { result.activities += it }
            }
            is SleepSessionRecord -> if ("sleep" in keys) {
                result.recordCount++
                RecordParsers.healthConnectSleep(HealthConnectJson.recordToJson(record))
                    ?.let { result.sleep += it }
            }
            is OxygenSaturationRecord -> if ("oxygen_saturation" in keys) {
                result.recordCount++
                RecordParsers.healthConnectSpo2(HealthConnectJson.recordToJson(record))
                    ?.let { result.spo2 += it }
            }
            is RestingHeartRateRecord -> if ("resting_heart_rate" in keys) {
                result.recordCount++
                val raw = HealthConnectJson.recordToJson(record)
                result.daily += RecordParsers.healthConnectRestingHr(listOf(raw), zone)
            }
        }
    }

    // ------------------------------------------------------------ reading helpers

    private suspend fun readRange(
        client: HealthConnectClient,
        filter: TimeRangeFilter,
        keys: Set<String>,
        zone: ZoneId
    ): SourceBatch {
        val result = RangeData()
        if ("exercise" in keys) {
            val records = readAll<ExerciseSessionRecord>(client, filter)
            result.recordCount += records.size
            for (record in records) {
                RecordParsers.healthConnectActivity(HealthConnectJson.recordToJson(record))
                    ?.let { result.activities += it }
            }
        }
        if ("sleep" in keys) {
            val records = readAll<SleepSessionRecord>(client, filter)
            result.recordCount += records.size
            for (record in records) {
                RecordParsers.healthConnectSleep(HealthConnectJson.recordToJson(record))
                    ?.let { result.sleep += it }
            }
        }
        if ("oxygen_saturation" in keys) {
            val records = readAll<OxygenSaturationRecord>(client, filter)
            result.recordCount += records.size
            for (record in records) {
                RecordParsers.healthConnectSpo2(HealthConnectJson.recordToJson(record))
                    ?.let { result.spo2 += it }
            }
        }
        if ("resting_heart_rate" in keys) {
            val records = readAll<RestingHeartRateRecord>(client, filter)
            result.recordCount += records.size
            val raws = records.map { HealthConnectJson.recordToJson(it) }
            result.daily += RecordParsers.healthConnectRestingHr(raws, zone)
        }
        return result.toBatch()
    }

    private suspend inline fun <reified T : Record> readAll(
        client: HealthConnectClient,
        filter: TimeRangeFilter
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        var previousToken: String? = null
        var pages = 0
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = T::class,
                    timeRangeFilter = filter,
                    pageToken = token
                )
            )
            out += response.records
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
        return out
    }

    // ------------------------------------------------------------ helpers

    private class RangeData {
        val activities = mutableListOf<IncomingActivity>()
        val sleep = mutableListOf<IncomingSleep>()
        val spo2 = mutableListOf<IncomingSpo2>()
        val daily = mutableListOf<com.personal.fitcoach.domain.sync.DailyPatchRow>()
        val deletedSourceIds = mutableListOf<String>()
        var recordCount = 0

        fun toBatch(): SourceBatch = SourceBatch(
            activities = activities,
            sleep = sleep,
            spo2 = spo2,
            daily = daily,
            deletedSourceIds = deletedSourceIds,
            recordCount = recordCount
        )
    }

    private fun syncKeysFor(granted: Set<String>): Set<String> {
        val keys = LinkedHashSet<String>()
        if (READ_EXERCISE in granted) keys += "exercise"
        if (READ_SLEEP in granted) keys += "sleep"
        if (READ_OXYGEN_SATURATION in granted) keys += "oxygen_saturation"
        if (READ_RESTING_HEART_RATE in granted) keys += "resting_heart_rate"
        return keys
    }

    private fun recordTypesFor(granted: Set<String>): Set<KClass<out Record>> {
        val types = LinkedHashSet<KClass<out Record>>()
        if (READ_EXERCISE in granted) types += ExerciseSessionRecord::class
        if (READ_SLEEP in granted) types += SleepSessionRecord::class
        if (READ_OXYGEN_SATURATION in granted) types += OxygenSaturationRecord::class
        if (READ_RESTING_HEART_RATE in granted) types += RestingHeartRateRecord::class
        return types
    }

    private fun permissionLabel(permission: String): String = when (permission) {
        READ_EXERCISE -> "Exercise"
        READ_SLEEP -> "Sleep"
        READ_OXYGEN_SATURATION -> "Blood oxygen"
        READ_RESTING_HEART_RATE -> "Resting heart rate"
        else -> permission
    }

    private companion object {
        const val MAX_PAGES = 500
        const val MAX_CHANGE_PAGES = 200
    }
}
