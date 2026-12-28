package com.personal.fitcoach.domain.report

import com.personal.fitcoach.domain.FieldUsage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Counts every leaf that is present in normalized records.
 *
 * Null values are never written into the normalized records, so a present leaf means a populated
 * value. Array paths use `[]`, for example `sessions[].log[].heartRate`.
 */
class FieldCounter {
    private val counts = LinkedHashMap<String, Int>()

    fun addRecord(record: JsonObject) {
        walkObject(record, "")
    }

    private fun walkObject(obj: JsonObject, prefix: String) {
        for ((key, value) in obj) {
            val path = if (prefix.isEmpty()) key else "$prefix.$key"
            when (value) {
                is JsonObject -> walkObject(value, path)
                is JsonArray -> value.forEach { element ->
                    if (element is JsonObject) walkObject(element, "$path[]")
                }
                JsonNull -> Unit
                is JsonPrimitive -> counts[path] = (counts[path] ?: 0) + 1
            }
        }
    }

    fun usages(): List<FieldUsage> = counts.map { (path, populated) -> FieldUsage(path, populated) }
}
