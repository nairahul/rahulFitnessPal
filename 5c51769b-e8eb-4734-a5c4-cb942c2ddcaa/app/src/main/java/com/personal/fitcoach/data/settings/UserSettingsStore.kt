package com.personal.fitcoach.data.settings

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * App settings: heart rate, weekly goal and the coach model IDs.
 * Default max HR = 220 - age, a rough estimate. The user can set a max HR value instead.
 */
data class UserSettings(
    val age: Int = DEFAULT_AGE,
    val maxHrOverride: Int? = null,
    /** Weekly running distance goal in kilometres. */
    val weeklyGoalKm: Double = DEFAULT_WEEKLY_GOAL_KM,
    /** Gemini model for the coach. Used first. */
    val coachModelPrimary: String = DEFAULT_COACH_MODEL,
    /** Gemini model for the coach. Used once when the primary model hits a rate limit. */
    val coachModelFallback: String = DEFAULT_COACH_FALLBACK,
    /** True after the user has seen and accepted the free-tier data notice. */
    val coachNoticeAccepted: Boolean = false
) {
    /** Rough estimate: 220 minus age. */
    val estimatedMaxHr: Int get() = 220 - age

    /** The value used for the heart rate zones. */
    val maxHr: Int get() = maxHrOverride ?: estimatedMaxHr

    val usesOverride: Boolean get() = maxHrOverride != null

    companion object {
        const val DEFAULT_AGE = 30
        const val MIN_AGE = 10
        const val MAX_AGE = 100
        const val MIN_MAX_HR = 80
        const val MAX_MAX_HR = 240
        const val DEFAULT_WEEKLY_GOAL_KM = 20.0
        const val MIN_WEEKLY_GOAL_KM = 1.0
        const val MAX_WEEKLY_GOAL_KM = 1000.0
        const val DEFAULT_COACH_MODEL = "gemini-4-hydrogen"
        const val DEFAULT_COACH_FALLBACK = "gemini-3.1-flash-lite"

        private val MODEL_ID_PATTERN = Regex("^[A-Za-z0-9._-]+$")

        /** A model ID has no spaces, slashes or leading "models/". */
        fun isValidModelId(id: String): Boolean =
            id.isNotBlank() && id.length <= 100 && MODEL_ID_PATTERN.matches(id)
    }
}

/** Stores settings in SharedPreferences. */
@Singleton
class UserSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("fitcoach_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    fun setAge(age: Int) {
        val value = age.coerceIn(UserSettings.MIN_AGE, UserSettings.MAX_AGE)
        prefs.edit().putInt(KEY_AGE, value).apply()
        _settings.value = read()
    }

    fun setMaxHrOverride(bpm: Int?) {
        if (bpm == null) {
            prefs.edit().remove(KEY_MAX_HR).apply()
        } else {
            val value = bpm.coerceIn(UserSettings.MIN_MAX_HR, UserSettings.MAX_MAX_HR)
            prefs.edit().putInt(KEY_MAX_HR, value).apply()
        }
        _settings.value = read()
    }

    fun setWeeklyGoalKm(goalKm: Double) {
        val value = goalKm.coerceIn(
            UserSettings.MIN_WEEKLY_GOAL_KM,
            UserSettings.MAX_WEEKLY_GOAL_KM
        )
        // Store tenths of a kilometre as an integer, so the value is exact.
        prefs.edit().putInt(KEY_WEEKLY_GOAL_TENTHS, (value * 10.0).roundToInt()).apply()
        _settings.value = read()
    }

    /** Saves the primary and fallback model IDs. A blank or invalid ID goes back to its default. */
    fun setCoachModels(primary: String, fallback: String) {
        val primaryValue = primary.trim().takeIf { UserSettings.isValidModelId(it) }
            ?: UserSettings.DEFAULT_COACH_MODEL
        val fallbackValue = fallback.trim().takeIf { UserSettings.isValidModelId(it) }
            ?: UserSettings.DEFAULT_COACH_FALLBACK
        prefs.edit()
            .putString(KEY_COACH_MODEL_PRIMARY, primaryValue)
            .putString(KEY_COACH_MODEL_FALLBACK, fallbackValue)
            .apply()
        _settings.value = read()
    }

    fun setCoachNoticeAccepted(accepted: Boolean) {
        prefs.edit().putBoolean(KEY_COACH_NOTICE_ACCEPTED, accepted).apply()
        _settings.value = read()
    }

    private fun read(): UserSettings {
        val age = prefs.getInt(KEY_AGE, UserSettings.DEFAULT_AGE)
            .coerceIn(UserSettings.MIN_AGE, UserSettings.MAX_AGE)
        val override = prefs.getInt(KEY_MAX_HR, 0).takeIf { it > 0 }
            ?.coerceIn(UserSettings.MIN_MAX_HR, UserSettings.MAX_MAX_HR)
        val goalTenths = prefs.getInt(
            KEY_WEEKLY_GOAL_TENTHS,
            (UserSettings.DEFAULT_WEEKLY_GOAL_KM * 10.0).roundToInt()
        )
        val goal = (goalTenths / 10.0).coerceIn(
            UserSettings.MIN_WEEKLY_GOAL_KM,
            UserSettings.MAX_WEEKLY_GOAL_KM
        )
        val primary = prefs.getString(KEY_COACH_MODEL_PRIMARY, null)
            ?.takeIf { UserSettings.isValidModelId(it) }
            ?: UserSettings.DEFAULT_COACH_MODEL
        val fallback = prefs.getString(KEY_COACH_MODEL_FALLBACK, null)
            ?.takeIf { UserSettings.isValidModelId(it) }
            ?: UserSettings.DEFAULT_COACH_FALLBACK
        val noticeAccepted = prefs.getBoolean(KEY_COACH_NOTICE_ACCEPTED, false)
        return UserSettings(
            age = age,
            maxHrOverride = override,
            weeklyGoalKm = goal,
            coachModelPrimary = primary,
            coachModelFallback = fallback,
            coachNoticeAccepted = noticeAccepted
        )
    }

    private companion object {
        const val KEY_AGE = "age"
        const val KEY_MAX_HR = "max_hr_override"
        const val KEY_WEEKLY_GOAL_TENTHS = "weekly_goal_tenths"
        const val KEY_COACH_MODEL_PRIMARY = "coach_model_primary"
        const val KEY_COACH_MODEL_FALLBACK = "coach_model_fallback"
        const val KEY_COACH_NOTICE_ACCEPTED = "coach_notice_accepted"
    }
}
