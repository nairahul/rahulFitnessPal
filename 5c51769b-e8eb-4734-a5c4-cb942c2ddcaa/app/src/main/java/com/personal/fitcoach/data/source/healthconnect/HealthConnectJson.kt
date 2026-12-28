package com.personal.fitcoach.data.source.healthconnect

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * Dumps a Health Connect record into JSON by reading its public getters.
 *
 * Instant values become `<name>Ms` (UTC epoch milliseconds), ZoneOffset values become
 * `<name>Minutes`, Duration values become `<name>Ms`. Null values are never written.
 */
internal object HealthConnectJson {
    private const val MAX_DEPTH = 6
    private val skipped = setOf("class", "hashCode", "toString")

    fun recordToJson(record: Any): JsonObject = (toJson(record, 0) as? JsonObject) ?: JsonObject(emptyMap())

    private fun toJson(value: Any?, depth: Int): JsonElement? {
        if (value == null || depth > MAX_DEPTH) return null
        return when (value) {
            is JsonElement -> value
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Enum<*> -> JsonPrimitive(value.name)
            is Instant -> JsonPrimitive(value.toEpochMilli())
            is ZoneOffset -> JsonPrimitive(value.totalSeconds / 60)
            is Duration -> JsonPrimitive(value.toMillis())
            is List<*> -> buildJsonArray {
                value.forEach { element ->
                    val json = toJson(element, depth + 1) ?: return@forEach
                    if (json is JsonArray && json.isEmpty()) return@forEach
                    add(json)
                }
            }
            is Map<*, *> -> buildJsonObject {
                value.forEach { (k, v) ->
                    val json = toJson(v, depth + 1) ?: return@forEach
                    put(k.toString(), json)
                }
            }
            is Array<*> -> buildJsonArray {
                value.forEach { element ->
                    toJson(element, depth + 1)?.let { add(it) }
                }
            }
            else -> objectFromGetters(value, depth)
        }
    }

    private fun objectFromGetters(value: Any, depth: Int): JsonObject {
        val methods: List<Pair<String, Method>> = value.javaClass.declaredMethods
            .asSequence()
            .filter { method ->
                method.parameterCount == 0 &&
                    !Modifier.isStatic(method.modifiers) &&
                    !method.isSynthetic &&
                    method.returnType != Void.TYPE &&
                    (method.name.startsWith("get") || method.name.startsWith("is")) &&
                    method.name != "getClass"
            }
            .mapNotNull { method ->
                val raw = if (method.name.startsWith("get")) method.name.substring(3) else method.name
                val name = raw.replaceFirstChar { it.lowercaseChar() }
                if (name in skipped) null else name to method
            }
            .sortedBy { it.first }
            .toList()

        return buildJsonObject {
            for ((name, method) in methods) {
                val raw: Any? = try {
                    method.invoke(value)
                } catch (t: Throwable) {
                    null
                } ?: continue
                when (raw) {
                    is Instant -> put("${name}Ms", raw.toEpochMilli())
                    is ZoneOffset -> put("${name}Minutes", raw.totalSeconds / 60)
                    is Duration -> put("${name}Ms", raw.toMillis())
                    else -> {
                        val json = toJson(raw, depth + 1) ?: continue
                        if (json is JsonArray && json.isEmpty()) continue
                        if (json is JsonObject && json.isEmpty()) continue
                        put(name, json)
                    }
                }
            }
        }
    }
}
