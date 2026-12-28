package com.personal.fitcoach.data.source.samsung

import com.samsung.android.sdk.health.data.data.HealthDataPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Turns one Samsung Health data point into the sanitized-shape JSON that Stage 1 reports use. */
internal object SamsungRecordMapper {
    fun recordJson(point: HealthDataPoint, fields: List<SamsungField>, deviceName: String?): JsonObject =
        buildJsonObject {
            put("uid", point.uid)
            point.clientDataId?.let { put("clientDataId", it) }
            point.startTime?.toEpochMilli()?.let { put("startTimeMs", it) }
            point.endTime?.toEpochMilli()?.let { put("endTimeMs", it) }
            point.zoneOffset?.let { put("zoneOffsetMinutes", it.totalSeconds / 60) }
            point.updateTime?.toEpochMilli()?.let { put("updateTimeMs", it) }
            point.dataSource?.let { source ->
                putJsonObject("dataSource") {
                    source.appId?.let { put("appId", it) }
                    source.deviceId?.let { put("deviceId", it) }
                    deviceName?.let { put("deviceName", it) }
                }
            }
            for (field in fields) {
                val json = SamsungJson.valueToJson(field.get(point)) ?: continue
                if (json is JsonArray && json.isEmpty()) continue
                put(field.name, json)
            }
        }
}
