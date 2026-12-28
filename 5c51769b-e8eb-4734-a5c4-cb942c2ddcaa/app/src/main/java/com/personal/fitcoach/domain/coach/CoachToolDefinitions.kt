package com.personal.fitcoach.domain.coach

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Function declarations for the Gemini `generateContent` request (`tools.functionDeclarations`).
 * Tool names and argument names match [CoachToolExecutor].
 */
object CoachToolDefinitions {
    const val FIND_ACTIVITIES = "find_activities"
    const val GET_ACTIVITY = "get_activity"
    const val GET_RECORDS = "get_records"
    const val GET_PERIOD_SUMMARY = "get_period_summary"
    const val GET_RECOVERY = "get_recovery"
    const val FIND_SIMILAR_RUNS = "find_similar_runs"
    const val GET_WEATHER = "get_weather"

    const val MAX_LIMIT = 20

    val declarations: List<JsonObject> = listOf(
        buildJsonObject {
            put("name", FIND_ACTIVITIES)
            put(
                "description",
                "Find stored activities with optional type and local date filters. Returns compact rows " +
                    "with id, date, distance, duration, pace (speed for cycling) and average heart rate. " +
                    "At most 20 rows."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("type") {
                            put("type", "string")
                            put("description", "Activity type, for example RUNNING, WALKING or BIKING. RUNNING also matches TREADMILL and TRAIL_RUNNING. Omit for all types.")
                        }
                        putJsonObject("from") {
                            put("type", "string")
                            put("description", "First local date, yyyy-MM-dd. Optional.")
                        }
                        putJsonObject("to") {
                            put("type", "string")
                            put("description", "Last local date, yyyy-MM-dd, inclusive. Optional.")
                        }
                        putJsonObject("sortBy") {
                            put("type", "string")
                            put("enum", stringArray("date", "distance", "duration"))
                            put("description", "Sort key. Default date.")
                        }
                        putJsonObject("order") {
                            put("type", "string")
                            put("enum", stringArray("asc", "desc"))
                            put("description", "Sort order. Default desc.")
                        }
                        putJsonObject("limit") {
                            put("type", "integer")
                            put("description", "Number of rows, 1 to 20. Default 10.")
                        }
                    }
                )
            )
        },
        buildJsonObject {
            put("name", GET_ACTIVITY)
            put(
                "description",
                "Get one activity: summary, per-kilometre splits (pace, average heart rate, elevation change), " +
                    "time in the five heart rate zones and the user's notes. No GPS points."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("id") {
                            put("type", "integer")
                            put("description", "Activity id from find_activities or find_similar_runs.")
                        }
                    },
                    required = listOf("id")
                )
            )
        },
        buildJsonObject {
            put("name", GET_RECORDS)
            put(
                "description",
                "Running records with the run they belong to: longest distance, longest duration and fastest " +
                    "1 km, 5 km and 10 km (sliding window over the route, pauses and GPS spikes ignored). " +
                    "For a non-running type, returns longest distance and longest duration only."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("type") {
                            put("type", "string")
                            put("description", "Activity type. Default RUNNING.")
                        }
                    }
                )
            )
        },
        buildJsonObject {
            put("name", GET_PERIOD_SUMMARY)
            put(
                "description",
                "Totals of distance, active time and count between two local dates (inclusive), " +
                    "with totals per activity type and groups by week (Monday start), month, day or type."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("from") {
                            put("type", "string")
                            put("description", "First local date, yyyy-MM-dd. Default: 27 days before 'to'.")
                        }
                        putJsonObject("to") {
                            put("type", "string")
                            put("description", "Last local date, yyyy-MM-dd. Default today.")
                        }
                        putJsonObject("groupBy") {
                            put("type", "string")
                            put("enum", stringArray("week", "month", "day", "type"))
                            put("description", "Grouping. Default week.")
                        }
                    }
                )
            )
        },
        buildJsonObject {
            put("name", GET_RECOVERY)
            put(
                "description",
                "Recovery data between two local dates (inclusive): sleep per night (hours), resting heart " +
                    "rate per day (bpm) and blood oxygen SpO2 per day (percent)."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("from") {
                            put("type", "string")
                            put("description", "First local date, yyyy-MM-dd. Default: 13 days before 'to'.")
                        }
                        putJsonObject("to") {
                            put("type", "string")
                            put("description", "Last local date, yyyy-MM-dd. Default today.")
                        }
                    }
                )
            )
        },
        buildJsonObject {
            put("name", FIND_SIMILAR_RUNS)
            put(
                "description",
                "Find up to 5 recent activities of the same type as activity 'id' whose distance is within " +
                    "15 % of its distance. Use it to compare a run with similar runs."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("id") {
                            put("type", "integer")
                            put("description", "Activity id to compare with.")
                        }
                    },
                    required = listOf("id")
                )
            )
        },
        buildJsonObject {
            put("name", GET_WEATHER)
            put(
                "description",
                "Weather at the start hour of an activity that has a route (Open-Meteo): temperature, " +
                    "feels-like, humidity, precipitation, wind and conditions. Coordinates are rounded to 2 decimals."
            )
            put(
                "parameters",
                schema(
                    properties = buildJsonObject {
                        putJsonObject("activityId") {
                            put("type", "integer")
                            put("description", "Activity id.")
                        }
                    },
                    required = listOf("activityId")
                )
            )
        }
    )

    private fun schema(properties: JsonObject, required: List<String> = emptyList()): JsonObject =
        buildJsonObject {
            put("type", "object")
            put("properties", properties)
            if (required.isNotEmpty()) {
                putJsonArray("required") { required.forEach { add(it) } }
            }
        }

    private fun stringArray(vararg values: String): JsonArray = buildJsonArray {
        values.forEach { add(it) }
    }
}
