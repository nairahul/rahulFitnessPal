package com.personal.fitcoach.data.source.healthconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import kotlin.reflect.KClass

/** Android permission for exercise routes. The value is from the HealthPermission reference. */
internal const val PERMISSION_READ_EXERCISE_ROUTES = "android.permission.health.READ_EXERCISE_ROUTES"

// Permission strings from the official Health Connect data types page.
internal const val READ_EXERCISE = "android.permission.health.READ_EXERCISE"
private const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
internal const val READ_RESTING_HEART_RATE = "android.permission.health.READ_RESTING_HEART_RATE"
private const val READ_STEPS = "android.permission.health.READ_STEPS"
private const val READ_TOTAL_CALORIES_BURNED = "android.permission.health.READ_TOTAL_CALORIES_BURNED"
private const val READ_ACTIVE_CALORIES_BURNED = "android.permission.health.READ_ACTIVE_CALORIES_BURNED"
private const val READ_DISTANCE = "android.permission.health.READ_DISTANCE"
private const val READ_SPEED = "android.permission.health.READ_SPEED"
private const val READ_ELEVATION_GAINED = "android.permission.health.READ_ELEVATION_GAINED"
private const val READ_FLOORS_CLIMBED = "android.permission.health.READ_FLOORS_CLIMBED"
internal const val READ_SLEEP = "android.permission.health.READ_SLEEP"
internal const val READ_OXYGEN_SATURATION = "android.permission.health.READ_OXYGEN_SATURATION"
private const val READ_SKIN_TEMPERATURE = "android.permission.health.READ_SKIN_TEMPERATURE"
private const val READ_BODY_TEMPERATURE = "android.permission.health.READ_BODY_TEMPERATURE"
private const val READ_WEIGHT = "android.permission.health.READ_WEIGHT"
private const val READ_HEIGHT = "android.permission.health.READ_HEIGHT"
private const val READ_BODY_FAT = "android.permission.health.READ_BODY_FAT"
private const val READ_BASAL_METABOLIC_RATE = "android.permission.health.READ_BASAL_METABOLIC_RATE"
private const val READ_LEAN_BODY_MASS = "android.permission.health.READ_LEAN_BODY_MASS"
private const val READ_BODY_WATER_MASS = "android.permission.health.READ_BODY_WATER_MASS"
private const val READ_BLOOD_GLUCOSE = "android.permission.health.READ_BLOOD_GLUCOSE"
private const val READ_BLOOD_PRESSURE = "android.permission.health.READ_BLOOD_PRESSURE"
private const val READ_HYDRATION = "android.permission.health.READ_HYDRATION"

internal class HealthConnectTypeSpec(
    val key: String,
    val label: String,
    val permission: String,
    val recordClass: KClass<out Record>? = null,
    val note: String? = null
)

/** The Health Connect record types that mirror the Samsung Health types. */
internal object HealthConnectCatalog {
    val specs: List<HealthConnectTypeSpec> = listOf(
        HealthConnectTypeSpec("exercise", "Exercise", READ_EXERCISE, ExerciseSessionRecord::class),
        HealthConnectTypeSpec(
            "exercise_route", "Exercise route", PERMISSION_READ_EXERCISE_ROUTES, null,
            note = "No record of its own. Route points come inside Exercise sessions (ExerciseRouteResult)."
        ),
        HealthConnectTypeSpec("heart_rate", "Heart rate", READ_HEART_RATE, HeartRateRecord::class),
        HealthConnectTypeSpec("resting_heart_rate", "Resting heart rate", READ_RESTING_HEART_RATE, RestingHeartRateRecord::class),
        HealthConnectTypeSpec("steps", "Steps", READ_STEPS, StepsRecord::class),
        HealthConnectTypeSpec("total_calories", "Total calories burned", READ_TOTAL_CALORIES_BURNED, TotalCaloriesBurnedRecord::class),
        HealthConnectTypeSpec("active_calories", "Active calories burned", READ_ACTIVE_CALORIES_BURNED, ActiveCaloriesBurnedRecord::class),
        HealthConnectTypeSpec("distance", "Distance", READ_DISTANCE, DistanceRecord::class),
        HealthConnectTypeSpec("speed", "Speed", READ_SPEED, SpeedRecord::class),
        HealthConnectTypeSpec("elevation_gained", "Elevation gained", READ_ELEVATION_GAINED, ElevationGainedRecord::class),
        HealthConnectTypeSpec("floors_climbed", "Floors climbed", READ_FLOORS_CLIMBED, FloorsClimbedRecord::class),
        HealthConnectTypeSpec("sleep", "Sleep", READ_SLEEP, SleepSessionRecord::class),
        HealthConnectTypeSpec("oxygen_saturation", "Blood oxygen", READ_OXYGEN_SATURATION, OxygenSaturationRecord::class),
        HealthConnectTypeSpec("skin_temperature", "Skin temperature", READ_SKIN_TEMPERATURE, SkinTemperatureRecord::class),
        HealthConnectTypeSpec("body_temperature", "Body temperature", READ_BODY_TEMPERATURE, BodyTemperatureRecord::class),
        HealthConnectTypeSpec("weight", "Weight", READ_WEIGHT, WeightRecord::class),
        HealthConnectTypeSpec("height", "Height", READ_HEIGHT, HeightRecord::class),
        HealthConnectTypeSpec("body_fat", "Body fat", READ_BODY_FAT, BodyFatRecord::class),
        HealthConnectTypeSpec("basal_metabolic_rate", "Basal metabolic rate", READ_BASAL_METABOLIC_RATE, BasalMetabolicRateRecord::class),
        HealthConnectTypeSpec("lean_body_mass", "Lean body mass", READ_LEAN_BODY_MASS, LeanBodyMassRecord::class),
        HealthConnectTypeSpec("body_water_mass", "Body water mass", READ_BODY_WATER_MASS, BodyWaterMassRecord::class),
        HealthConnectTypeSpec("blood_glucose", "Blood glucose", READ_BLOOD_GLUCOSE, BloodGlucoseRecord::class),
        HealthConnectTypeSpec("blood_pressure", "Blood pressure", READ_BLOOD_PRESSURE, BloodPressureRecord::class),
        HealthConnectTypeSpec("hydration", "Hydration", READ_HYDRATION, HydrationRecord::class)
    )

    val allPermissions: Set<String> = specs.map { it.permission }.toSet()
}
