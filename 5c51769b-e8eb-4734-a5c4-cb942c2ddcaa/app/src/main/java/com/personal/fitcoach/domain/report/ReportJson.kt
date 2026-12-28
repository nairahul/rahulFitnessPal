package com.personal.fitcoach.domain.report

import com.personal.fitcoach.domain.ProbeSnapshot
import com.personal.fitcoach.domain.SourceReport
import com.personal.fitcoach.domain.SourceStatus
import com.personal.fitcoach.domain.TypeReport
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant

/** Turns a [ProbeSnapshot] into the JSON report that the user exports. */
object ReportJson {
    private val pretty = Json { prettyPrint = true }

    fun encode(snapshot: ProbeSnapshot): String {
        val root = buildJsonObject {
            put("app", "RahulFitnessPal")
            put("report", "stage1-debug")
            put("generatedAtMs", snapshot.generatedAtMs)
            put("generatedAtIso", iso(snapshot.generatedAtMs))
            put("zoneId", snapshot.zoneId)
            put("zoneOffsetMinutes", snapshot.zoneOffsetMinutes)
            put("windowDays", snapshot.days)
            putJsonArray("sources") { snapshot.reports.forEach { add(sourceJson(it)) } }
        }
        return pretty.encodeToString(JsonObject.serializer(), root)
    }

    private fun sourceJson(report: SourceReport): JsonObject = buildJsonObject {
        put("source", report.source.key)
        put("label", report.source.label)
        put("status", report.status.name)
        put("statusTitle", report.statusTitle)
        report.statusDetail?.let { put("statusDetail", it) }
        putJsonArray("types") { report.types.forEach { add(typeJson(it)) } }
    }

    private fun typeJson(type: TypeReport): JsonObject = buildJsonObject {
        put("key", type.key)
        put("label", type.label)
        put("permission", type.permission.name)
        put("readSupported", type.readSupported)
        type.recordCount?.let { put("recordCount", it) }
        type.firstStartMs?.let {
            put("firstStartMs", it)
            put("firstStartIso", iso(it))
        }
        type.lastEndMs?.let {
            put("lastEndMs", it)
            put("lastEndIso", iso(it))
        }
        putJsonArray("fields") {
            type.fields.forEach { usage ->
                add(
                    buildJsonObject {
                        put("path", usage.path)
                        put("populated", usage.populated)
                    }
                )
            }
        }
        putJsonArray("devices") { type.devices.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        putJsonObject("highlights") { type.highlights.forEach { (label, value) -> put(label, value) } }
        type.note?.let { put("note", it) }
        type.error?.let { put("error", it) }
        type.sample?.let { sample ->
            put("sampleLabel", sample.label)
            put("sample", sample.json)
        }
    }

    /** Labels that mark a source status as a problem the user must act on. */
    fun isProblem(status: SourceStatus): Boolean = status != SourceStatus.READY && status != SourceStatus.NEEDS_PERMISSION

    private fun iso(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()
}
