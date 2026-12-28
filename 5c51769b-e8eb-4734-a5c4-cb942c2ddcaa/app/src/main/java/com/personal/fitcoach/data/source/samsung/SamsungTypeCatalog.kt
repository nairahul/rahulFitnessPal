package com.personal.fitcoach.data.source.samsung

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.AggregateOperation
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.data.UserDataPoint
import com.samsung.android.sdk.health.data.data.entries.BloodGlucose
import com.samsung.android.sdk.health.data.data.entries.ExerciseSession
import com.samsung.android.sdk.health.data.data.entries.HeartRate
import com.samsung.android.sdk.health.data.data.entries.OxygenSaturation
import com.samsung.android.sdk.health.data.data.entries.SkinTemperature
import com.samsung.android.sdk.health.data.data.entries.SleepSession
import com.samsung.android.sdk.health.data.data.entries.SwimmingLog
import com.samsung.android.sdk.health.data.request.AggregateRequest
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalDateFilter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant
import java.time.LocalTime

/** How one Samsung Health data type is read. */
internal enum class SamsungReadKind {
    /** readData with a LocalTimeFilter (paginated). */
    TIME_POINTS,

    /** readData with a LocalDateFilter (paginated). */
    DATE_POINTS,

    /** readData with the user profile builder (one data point). */
    USER_PROFILE,

    /** No read call exists. The permission is used by Exercise sessions (route points). */
    PERMISSION_ONLY,

    /** aggregateData with a daily LocalTimeGroup. */
    STEPS_DAILY,

    /** aggregateData with a daily LocalTimeGroup for four activity summary operations. */
    ACTIVITY_SUMMARY_DAILY,

    /** aggregateData on goal operations with a LocalDateFilter. */
    GOAL_AGGREGATE
}

internal class SamsungField(val name: String, val get: (HealthDataPoint) -> Any?)

internal class ProfileField(val name: String, val get: (UserDataPoint) -> Any?)

internal data class GoalBucket(val startMs: Long, val endMs: Long, val value: Any?)

internal data class GoalReadResult(val buckets: List<GoalBucket>, val pageToken: String?)

internal sealed interface GoalOp {
    val name: String
    suspend fun read(store: HealthDataStore, filter: LocalDateFilter, pageToken: String?): GoalReadResult
}

internal class GoalOpImpl<T : Any>(
    override val name: String,
    private val op: AggregateOperation<T, AggregateRequest.AllSourceLocalDateBuilder<T>>
) : GoalOp {
    override suspend fun read(store: HealthDataStore, filter: LocalDateFilter, pageToken: String?): GoalReadResult {
        val builder = op.requestBuilder
        builder.setLocalDateFilter(filter)
        if (pageToken != null) builder.setPageToken(pageToken)
        val response = store.aggregateData(builder.build())
        val buckets = response.dataList.map {
            GoalBucket(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.value)
        }
        return GoalReadResult(buckets, response.pageToken)
    }
}

internal class SamsungTypeSpec(
    val key: String,
    val label: String,
    val dataType: DataType,
    val kind: SamsungReadKind,
    val fields: List<SamsungField> = emptyList(),
    val profileFields: List<ProfileField> = emptyList(),
    val goalOps: List<GoalOp> = emptyList()
)

/**
 * Every data type that Samsung Health Data SDK 1.1.0 exposes (all members of [DataTypes]),
 * with the exact field getters that exist in the AAR.
 *
 * Units come from the official ExerciseSession reference: distance in metres, speed in m/s,
 * heart rate in bpm, calories in kcal, altitude in metres, power in W, cadence in cycles or
 * swings per minute.
 */
internal object SamsungTypeCatalog {

    private fun field(name: String, get: (HealthDataPoint) -> Any?) = SamsungField(name, get)

    private val exerciseFields = listOf(
        field("exerciseType") { it.getValue(DataType.ExerciseType.EXERCISE_TYPE)?.name },
        field("customTitle") { it.getValue(DataType.ExerciseType.CUSTOM_TITLE) },
        field("sessions") { point ->
            point.getValue(DataType.ExerciseType.SESSIONS)?.map { SamsungJson.exerciseSession(it) }
        }
    )

    private val heartRateFields = listOf(
        field("heartRate") { it.getValue(DataType.HeartRateType.HEART_RATE) },
        field("minHeartRate") { it.getValue(DataType.HeartRateType.MIN_HEART_RATE) },
        field("maxHeartRate") { it.getValue(DataType.HeartRateType.MAX_HEART_RATE) },
        field("seriesData") { point ->
            point.getValue(DataType.HeartRateType.SERIES_DATA)?.map { SamsungJson.heartRateSeries(it) }
        }
    )

    private val bloodOxygenFields = listOf(
        field("oxygenSaturation") { it.getValue(DataType.BloodOxygenType.OXYGEN_SATURATION) },
        field("minOxygenSaturation") { it.getValue(DataType.BloodOxygenType.MIN_OXYGEN_SATURATION) },
        field("maxOxygenSaturation") { it.getValue(DataType.BloodOxygenType.MAX_OXYGEN_SATURATION) },
        field("seriesData") { point ->
            point.getValue(DataType.BloodOxygenType.SERIES_DATA)?.map { SamsungJson.oxygenSeries(it) }
        }
    )

    private val skinTemperatureFields = listOf(
        field("skinTemperature") { it.getValue(DataType.SkinTemperatureType.SKIN_TEMPERATURE) },
        field("minSkinTemperature") { it.getValue(DataType.SkinTemperatureType.MIN_SKIN_TEMPERATURE) },
        field("maxSkinTemperature") { it.getValue(DataType.SkinTemperatureType.MAX_SKIN_TEMPERATURE) },
        field("seriesData") { point ->
            point.getValue(DataType.SkinTemperatureType.SERIES_DATA)?.map { SamsungJson.skinTemperatureSeries(it) }
        }
    )

    private val floorsClimbedFields = listOf(
        field("floor") { it.getValue(DataType.FloorsClimbedType.FLOOR) }
    )

    private val sleepFields = listOf(
        field("durationMs") { it.getValue(DataType.SleepType.DURATION)?.toMillis() },
        field("sleepScore") { it.getValue(DataType.SleepType.SLEEP_SCORE) },
        field("sessions") { point ->
            point.getValue(DataType.SleepType.SESSIONS)?.map { SamsungJson.sleepSession(it) }
        }
    )

    private val bodyCompositionFields = listOf(
        field("weight") { it.getValue(DataType.BodyCompositionType.WEIGHT) },
        field("height") { it.getValue(DataType.BodyCompositionType.HEIGHT) },
        field("bodyFat") { it.getValue(DataType.BodyCompositionType.BODY_FAT) },
        field("skeletalMuscle") { it.getValue(DataType.BodyCompositionType.SKELETAL_MUSCLE) },
        field("muscleMass") { it.getValue(DataType.BodyCompositionType.MUSCLE_MASS) },
        field("basalMetabolicRate") { it.getValue(DataType.BodyCompositionType.BASAL_METABOLIC_RATE) },
        field("bodyFatMass") { it.getValue(DataType.BodyCompositionType.BODY_FAT_MASS) },
        field("fatFreeMass") { it.getValue(DataType.BodyCompositionType.FAT_FREE_MASS) },
        field("fatFree") { it.getValue(DataType.BodyCompositionType.FAT_FREE) },
        field("skeletalMuscleMass") { it.getValue(DataType.BodyCompositionType.SKELETAL_MUSCLE_MASS) },
        field("totalBodyWater") { it.getValue(DataType.BodyCompositionType.TOTAL_BODY_WATER) },
        field("bodyMassIndex") { it.getValue(DataType.BodyCompositionType.BODY_MASS_INDEX) }
    )

    private val bloodGlucoseFields = listOf(
        field("glucoseLevel") { it.getValue(DataType.BloodGlucoseType.GLUCOSE_LEVEL) },
        field("seriesData") { point ->
            point.getValue(DataType.BloodGlucoseType.SERIES_DATA)?.map { SamsungJson.bloodGlucoseSeries(it) }
        },
        field("measurementType") { it.getValue(DataType.BloodGlucoseType.MEASUREMENT_TYPE)?.name },
        field("sampleSourceType") { it.getValue(DataType.BloodGlucoseType.SAMPLE_SOURCE_TYPE)?.name },
        field("mealTimeMs") { it.getValue(DataType.BloodGlucoseType.MEAL_TIME)?.toEpochMilli() },
        field("mealStatus") { it.getValue(DataType.BloodGlucoseType.MEAL_STATUS)?.name },
        field("insulinInjected") { it.getValue(DataType.BloodGlucoseType.INSULIN_INJECTED) },
        field("medicationTaken") { it.getValue(DataType.BloodGlucoseType.MEDICATION_TAKEN) }
    )

    private val bloodPressureFields = listOf(
        field("systolic") { it.getValue(DataType.BloodPressureType.SYSTOLIC) },
        field("diastolic") { it.getValue(DataType.BloodPressureType.DIASTOLIC) },
        field("mean") { it.getValue(DataType.BloodPressureType.MEAN) },
        field("pulseRate") { it.getValue(DataType.BloodPressureType.PULSE_RATE) },
        field("medicationTaken") { it.getValue(DataType.BloodPressureType.MEDICATION_TAKEN) }
    )

    private val bodyTemperatureFields = listOf(
        field("bodyTemperature") { it.getValue(DataType.BodyTemperatureType.BODY_TEMPERATURE) }
    )

    private val waterIntakeFields = listOf(
        field("amount") { it.getValue(DataType.WaterIntakeType.AMOUNT) }
    )

    private val nutritionFields = listOf(
        field("mealType") { it.getValue(DataType.NutritionType.MEAL_TYPE)?.name },
        field("calories") { it.getValue(DataType.NutritionType.CALORIES) },
        field("title") { it.getValue(DataType.NutritionType.TITLE) },
        field("totalFat") { it.getValue(DataType.NutritionType.TOTAL_FAT) },
        field("saturatedFat") { it.getValue(DataType.NutritionType.SATURATED_FAT) },
        field("polysaturatedFat") { it.getValue(DataType.NutritionType.POLYSATURATED_FAT) },
        field("monosaturatedFat") { it.getValue(DataType.NutritionType.MONOSATURATED_FAT) },
        field("transFat") { it.getValue(DataType.NutritionType.TRANS_FAT) },
        field("carbohydrate") { it.getValue(DataType.NutritionType.CARBOHYDRATE) },
        field("dietaryFiber") { it.getValue(DataType.NutritionType.DIETARY_FIBER) },
        field("sugar") { it.getValue(DataType.NutritionType.SUGAR) },
        field("protein") { it.getValue(DataType.NutritionType.PROTEIN) },
        field("cholesterol") { it.getValue(DataType.NutritionType.CHOLESTEROL) },
        field("sodium") { it.getValue(DataType.NutritionType.SODIUM) },
        field("potassium") { it.getValue(DataType.NutritionType.POTASSIUM) },
        field("vitaminA") { it.getValue(DataType.NutritionType.VITAMIN_A) },
        field("vitaminC") { it.getValue(DataType.NutritionType.VITAMIN_C) },
        field("calcium") { it.getValue(DataType.NutritionType.CALCIUM) },
        field("iron") { it.getValue(DataType.NutritionType.IRON) }
    )

    private val sleepApneaFields = listOf(
        field("detectedSign") { it.getValue(DataType.SleepApneaType.DETECTED_SIGN)?.name }
    )

    private val irregularRhythmFields = listOf(
        field("status") { it.getValue(DataType.IrregularHeartRhythmNotificationType.STATUS)?.name }
    )

    private val energyScoreFields = listOf(
        field("energyScore") { it.getValue(DataType.EnergyScoreType.ENERGY_SCORE) }
    )

    private val profileFields = listOf(
        ProfileField("dateOfBirth") { it.getValue(DataType.UserProfileDataType.DATE_OF_BIRTH) },
        ProfileField("height") { it.getValue(DataType.UserProfileDataType.HEIGHT) },
        ProfileField("weight") { it.getValue(DataType.UserProfileDataType.WEIGHT) },
        ProfileField("gender") { it.getValue(DataType.UserProfileDataType.GENDER)?.name },
        ProfileField("nickname") { it.getValue(DataType.UserProfileDataType.NICKNAME) }
    )

    /** All members of [DataTypes], in a stable display order. */
    val specs: List<SamsungTypeSpec> = listOf(
        SamsungTypeSpec("exercise", "Exercise", DataTypes.EXERCISE, SamsungReadKind.TIME_POINTS, exerciseFields),
        SamsungTypeSpec("exercise_location", "Exercise location", DataTypes.EXERCISE_LOCATION, SamsungReadKind.PERMISSION_ONLY),
        SamsungTypeSpec("heart_rate", "Heart rate", DataTypes.HEART_RATE, SamsungReadKind.TIME_POINTS, heartRateFields),
        SamsungTypeSpec("steps", "Steps", DataTypes.STEPS, SamsungReadKind.STEPS_DAILY),
        SamsungTypeSpec("activity_summary", "Activity summary", DataTypes.ACTIVITY_SUMMARY, SamsungReadKind.ACTIVITY_SUMMARY_DAILY),
        SamsungTypeSpec("floors_climbed", "Floors climbed", DataTypes.FLOORS_CLIMBED, SamsungReadKind.TIME_POINTS, floorsClimbedFields),
        SamsungTypeSpec("sleep", "Sleep", DataTypes.SLEEP, SamsungReadKind.TIME_POINTS, sleepFields),
        SamsungTypeSpec("blood_oxygen", "Blood oxygen", DataTypes.BLOOD_OXYGEN, SamsungReadKind.TIME_POINTS, bloodOxygenFields),
        SamsungTypeSpec("skin_temperature", "Skin temperature", DataTypes.SKIN_TEMPERATURE, SamsungReadKind.TIME_POINTS, skinTemperatureFields),
        SamsungTypeSpec("body_composition", "Body composition", DataTypes.BODY_COMPOSITION, SamsungReadKind.TIME_POINTS, bodyCompositionFields),
        SamsungTypeSpec("user_profile", "User profile", DataTypes.USER_PROFILE, SamsungReadKind.USER_PROFILE, profileFields = profileFields),
        SamsungTypeSpec("blood_glucose", "Blood glucose", DataTypes.BLOOD_GLUCOSE, SamsungReadKind.TIME_POINTS, bloodGlucoseFields),
        SamsungTypeSpec("blood_pressure", "Blood pressure", DataTypes.BLOOD_PRESSURE, SamsungReadKind.TIME_POINTS, bloodPressureFields),
        SamsungTypeSpec("body_temperature", "Body temperature", DataTypes.BODY_TEMPERATURE, SamsungReadKind.TIME_POINTS, bodyTemperatureFields),
        SamsungTypeSpec("water_intake", "Water intake", DataTypes.WATER_INTAKE, SamsungReadKind.TIME_POINTS, waterIntakeFields),
        SamsungTypeSpec("nutrition", "Nutrition", DataTypes.NUTRITION, SamsungReadKind.TIME_POINTS, nutritionFields),
        SamsungTypeSpec("energy_score", "Energy score", DataTypes.ENERGY_SCORE, SamsungReadKind.DATE_POINTS, energyScoreFields),
        SamsungTypeSpec("sleep_apnea", "Sleep apnea", DataTypes.SLEEP_APNEA, SamsungReadKind.TIME_POINTS, sleepApneaFields),
        SamsungTypeSpec(
            "irregular_heart_rhythm_notification",
            "Irregular heart rhythm notification",
            DataTypes.IRREGULAR_HEART_RHYTHM_NOTIFICATION,
            SamsungReadKind.TIME_POINTS,
            irregularRhythmFields
        ),
        SamsungTypeSpec(
            "sleep_goal", "Sleep goal", DataTypes.SLEEP_GOAL, SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(
                GoalOpImpl("lastBedTime", DataType.SleepGoalType.LAST_BED_TIME),
                GoalOpImpl("lastWakeUpTime", DataType.SleepGoalType.LAST_WAKE_UP_TIME)
            )
        ),
        SamsungTypeSpec(
            "steps_goal", "Steps goal", DataTypes.STEPS_GOAL, SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(GoalOpImpl("last", DataType.StepsGoalType.LAST))
        ),
        SamsungTypeSpec(
            "active_calories_burned_goal", "Active calories burned goal", DataTypes.ACTIVE_CALORIES_BURNED_GOAL,
            SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(GoalOpImpl("last", DataType.ActiveCaloriesBurnedGoalType.LAST))
        ),
        SamsungTypeSpec(
            "active_time_goal", "Active time goal", DataTypes.ACTIVE_TIME_GOAL, SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(GoalOpImpl("last", DataType.ActiveTimeGoalType.LAST))
        ),
        SamsungTypeSpec(
            "water_intake_goal", "Water intake goal", DataTypes.WATER_INTAKE_GOAL, SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(GoalOpImpl("last", DataType.WaterIntakeGoalType.LAST))
        ),
        SamsungTypeSpec(
            "nutrition_goal", "Nutrition goal", DataTypes.NUTRITION_GOAL, SamsungReadKind.GOAL_AGGREGATE,
            goalOps = listOf(GoalOpImpl("lastCalories", DataType.NutritionGoalType.LAST_CALORIES))
        )
    )
}

/** Converts SDK values to JSON without inventing units or defaults. */
internal object SamsungJson {

    fun exerciseSession(s: ExerciseSession): JsonObject = buildJsonObject {
        put("startTimeMs", s.startTime.toEpochMilli())
        put("endTimeMs", s.endTime.toEpochMilli())
        put("durationMs", s.duration.toMillis())
        put("exerciseType", s.exerciseType.name)
        put("countType", s.countType.name)
        s.customTitle?.let { put("customTitle", it) }
        s.distance?.let { put("distanceM", it) }
        put("calories", s.calories)
        s.altitudeGain?.let { put("altitudeGainM", it) }
        s.altitudeLoss?.let { put("altitudeLossM", it) }
        s.count?.let { put("count", it) }
        s.maxSpeed?.let { put("maxSpeedMps", it) }
        s.meanSpeed?.let { put("meanSpeedMps", it) }
        s.maxCalorieBurnRate?.let { put("maxCalorieBurnRate", it) }
        s.meanCalorieBurnRate?.let { put("meanCalorieBurnRate", it) }
        s.maxCadence?.let { put("maxCadence", it) }
        s.meanCadence?.let { put("meanCadence", it) }
        s.maxHeartRate?.let { put("maxHeartRateBpm", it) }
        s.meanHeartRate?.let { put("meanHeartRateBpm", it) }
        s.minHeartRate?.let { put("minHeartRateBpm", it) }
        s.maxAltitude?.let { put("maxAltitudeM", it) }
        s.minAltitude?.let { put("minAltitudeM", it) }
        s.inclineDistance?.let { put("inclineDistanceM", it) }
        s.declineDistance?.let { put("declineDistanceM", it) }
        s.maxPower?.let { put("maxPowerW", it) }
        s.meanPower?.let { put("meanPowerW", it) }
        s.maxRpm?.let { put("maxRpm", it) }
        s.meanRpm?.let { put("meanRpm", it) }
        s.comment?.let { put("comment", it) }
        s.vo2Max?.let { put("vo2Max", it) }
        s.autoDetected?.let { put("autoDetected", it) }
        s.swimmingLog?.let { put("swimmingLog", swimmingLog(it)) }
        val route = s.route.orEmpty()
        if (route.isNotEmpty()) {
            put(
                "route",
                buildJsonArray {
                    route.forEach { loc ->
                        add(
                            buildJsonObject {
                                put("timeMs", loc.timestamp.toEpochMilli())
                                put("latitude", loc.latitude)
                                put("longitude", loc.longitude)
                                loc.altitude?.let { put("altitude", it) }
                                loc.accuracy?.let { put("accuracy", it) }
                            }
                        )
                    }
                }
            )
        }
        val log = s.log.orEmpty()
        if (log.isNotEmpty()) {
            put(
                "log",
                buildJsonArray {
                    log.forEach { entry ->
                        val obj = buildJsonObject {
                            put("timeMs", entry.timestamp.toEpochMilli())
                            entry.heartRate?.let { put("heartRate", it) }
                            entry.speed?.let { put("speed", it) }
                            entry.cadence?.let { put("cadence", it) }
                            entry.count?.let { put("count", it) }
                            entry.power?.let { put("power", it) }
                        }
                        if (obj.size > 1) add(obj)
                    }
                }
            )
        }
    }

    private fun swimmingLog(log: SwimmingLog): JsonObject = buildJsonObject {
        put("poolLength", log.poolLength)
        log.poolLengthUnit?.let { put("poolLengthUnit", it) }
        log.totalDistance?.let { put("totalDistance", it) }
        log.totalDuration?.let { put("totalDurationMs", it.toMillis()) }
        val intervals = log.swimmingIntervals.orEmpty()
        if (intervals.isNotEmpty()) {
            put(
                "swimmingIntervals",
                buildJsonArray {
                    intervals.forEach { interval ->
                        add(
                            buildJsonObject {
                                put("durationMs", interval.duration.toMillis())
                                put("strokeCount", interval.strokeCount)
                                put("strokeType", interval.strokeType.name)
                                put("interval", interval.interval)
                            }
                        )
                    }
                }
            )
        }
    }

    fun heartRateSeries(series: HeartRate): JsonObject = buildJsonObject {
        put("heartRate", series.heartRate)
        put("min", series.min)
        put("max", series.max)
        put("startTimeMs", series.startTime.toEpochMilli())
        put("endTimeMs", series.endTime.toEpochMilli())
    }

    fun oxygenSeries(series: OxygenSaturation): JsonObject = buildJsonObject {
        put("oxygenSaturation", series.oxygenSaturation)
        put("min", series.min)
        put("max", series.max)
        put("startTimeMs", series.startTime.toEpochMilli())
        put("endTimeMs", series.endTime.toEpochMilli())
    }

    fun skinTemperatureSeries(series: SkinTemperature): JsonObject = buildJsonObject {
        put("skinTemperature", series.skinTemperature)
        put("min", series.min)
        put("max", series.max)
        put("startTimeMs", series.startTime.toEpochMilli())
        put("endTimeMs", series.endTime.toEpochMilli())
    }

    fun bloodGlucoseSeries(series: BloodGlucose): JsonObject = buildJsonObject {
        put("glucose", series.glucose)
        put("timeMs", series.timestamp.toEpochMilli())
    }

    fun sleepSession(session: SleepSession): JsonObject = buildJsonObject {
        put("startTimeMs", session.startTime.toEpochMilli())
        put("endTimeMs", session.endTime.toEpochMilli())
        put("durationMs", session.duration.toMillis())
        val stages = session.stages.orEmpty()
        if (stages.isNotEmpty()) {
            put(
                "stages",
                buildJsonArray {
                    stages.forEach { stage ->
                        add(
                            buildJsonObject {
                                put("startTimeMs", stage.startTime.toEpochMilli())
                                put("endTimeMs", stage.endTime.toEpochMilli())
                                put("stage", stage.stage.name)
                            }
                        )
                    }
                }
            )
        }
    }

    /** Converts a plain SDK value. Null stays null and is never written. */
    fun valueToJson(value: Any?): JsonElement? = when (value) {
        null -> null
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Enum<*> -> JsonPrimitive(value.name)
        is Instant -> JsonPrimitive(value.toEpochMilli())
        is Duration -> JsonPrimitive(value.toMillis())
        is LocalTime -> JsonPrimitive(value.toString())
        is List<*> -> JsonArray(value.mapNotNull { valueToJson(it) })
        else -> JsonPrimitive(value.toString())
    }
}
