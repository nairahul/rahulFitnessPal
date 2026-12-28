package com.personal.fitcoach.domain

import android.app.Activity

/**
 * One interface in front of every health data source.
 *
 * Stage 1 uses [probe] to describe what each source exposes. Later stages extend this interface
 * for sync.
 */
interface FitnessDataSource {
    val id: SourceId

    /**
     * Checks access, then reads the last [days] days for each type that has read access.
     *
     * Samsung Health may show its own permission popup when [activity] is not null.
     * Health Connect never shows a popup here: it returns [SourceStatus.NEEDS_PERMISSION] with
     * [SourceReport.missingPermissions] when permissions are missing.
     *
     * A refused type never blocks the others.
     */
    suspend fun probe(activity: Activity?, days: Int): SourceReport

    /**
     * Samsung Health only: opens the install or update screen when the SDK offers a resolution.
     * Returns true when a screen was opened.
     */
    fun resolve(activity: Activity): Boolean
}
