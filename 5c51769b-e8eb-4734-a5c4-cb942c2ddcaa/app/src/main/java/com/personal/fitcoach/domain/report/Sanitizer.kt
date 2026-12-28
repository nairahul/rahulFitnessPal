package com.personal.fitcoach.domain.report

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * Removes personal data from a record before it is shown or exported.
 *
 * - `latitude` and `longitude` values become 0.
 * - `name`, `nickname`, `dateOfBirth`, `birthDate` and `birthday` keys are removed.
 */
object Sanitizer {
    private val personalKeys = setOf("name", "nickname", "dateofbirth", "birthdate", "birthday")
    private val coordinateKeys = setOf("latitude", "longitude")

    fun sanitize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            for ((key, value) in element) {
                val lower = key.lowercase()
                when {
                    lower in personalKeys -> Unit
                    lower in coordinateKeys -> put(key, JsonPrimitive(0))
                    else -> put(key, sanitize(value))
                }
            }
        }
        is JsonArray -> buildJsonArray {
            element.forEach { add(sanitize(it)) }
        }
        else -> element
    }

    fun sanitize(obj: JsonObject): JsonObject = sanitize(obj as JsonElement) as JsonObject
}
