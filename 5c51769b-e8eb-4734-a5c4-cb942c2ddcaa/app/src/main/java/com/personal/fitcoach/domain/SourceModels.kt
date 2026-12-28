package com.personal.fitcoach.domain

import kotlinx.serialization.json.JsonObject

/** The two data sources. Samsung Health is primary, Health Connect is the fallback. */
enum class SourceId(val key: String, val label: String) {
    SAMSUNG_HEALTH("samsung_health", "Samsung Health"),
    HEALTH_CONNECT("health_connect", "Health Connect")
}

/** Result state of one source. */
enum class SourceStatus {
    /** Access is usable. Some types may still be refused (see [SourceReport.types]). */
    READY,

    /** Health Connect only: the app must ask for the permissions in [SourceReport.missingPermissions]. */
    NEEDS_PERMISSION,

    /** Samsung Health is not installed. */
    MISSING,

    /** The installed Samsung Health is older than the SDK needs. */
    OUTDATED,

    /** Samsung Health is disabled. */
    DISABLED,

    /** Samsung Health first-run setup (terms) is not done. */
    NOT_INITIALIZED,

    /** Health Connect needs an update. */
    UPDATE_REQUIRED,

    /** Samsung Health blocked the app because the signature is not registered and developer mode is off. */
    DEVELOPER_MODE_OFF,

    /** Any other failure. */
    ERROR
}

enum class PermissionState(val label: String) {
    GRANTED("Granted"),
    REFUSED("Refused"),
    NOT_REQUESTED("Not requested"),
    NOT_APPLICABLE("Not needed")
}

/** One field path that has at least one populated value, and how many values it has. */
data class FieldUsage(val path: String, val populated: Int)

data class Highlight(val label: String, val value: String)

/** One sample record, already sanitized (no coordinates, no name, no birth date). */
data class SampleRecord(val label: String, val json: JsonObject)

data class TypeReport(
    val key: String,
    val label: String,
    val permission: PermissionState,
    val readSupported: Boolean,
    val recordCount: Int? = null,
    val firstStartMs: Long? = null,
    val lastEndMs: Long? = null,
    val fields: List<FieldUsage> = emptyList(),
    val devices: List<String> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    val sample: SampleRecord? = null,
    val note: String? = null,
    val error: String? = null
)

data class SourceReport(
    val source: SourceId,
    val status: SourceStatus,
    val statusTitle: String,
    val statusDetail: String? = null,
    /** True when the SDK offers a screen to install or update Samsung Health. */
    val canResolve: Boolean = false,
    /** Health Connect permission names the app must ask for. Empty unless [status] is NEEDS_PERMISSION. */
    val missingPermissions: Set<String> = emptySet(),
    val types: List<TypeReport> = emptyList()
)

data class ProbeSnapshot(
    val generatedAtMs: Long,
    val zoneId: String,
    val zoneOffsetMinutes: Int,
    val days: Int,
    val reports: List<SourceReport>
) {
    /** Types whose permission the user refused or did not grant. */
    val refusedTypes: List<Pair<SourceId, TypeReport>>
        get() = reports.flatMap { report ->
            report.types.filter { it.permission == PermissionState.REFUSED }.map { report.source to it }
        }
}
