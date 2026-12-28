package com.personal.fitcoach.ui.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.repo.ProgressRepository
import com.personal.fitcoach.data.settings.UserSettings
import com.personal.fitcoach.data.settings.UserSettingsStore
import com.personal.fitcoach.domain.progress.GoalStatus
import com.personal.fitcoach.domain.progress.HrZonePacePoint
import com.personal.fitcoach.domain.progress.LoadWarning
import com.personal.fitcoach.domain.progress.Period
import com.personal.fitcoach.domain.progress.PeriodAggregate
import com.personal.fitcoach.domain.progress.ProgressActivity
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.progress.RunningRecords
import com.personal.fitcoach.domain.progress.TrendPoint
import com.personal.fitcoach.domain.track.TrackPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class ProgressUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val types: List<String> = emptyList(),
    val selectedType: String? = null,
    val period: Period = Period.WEEK,
    val volumeSeries: List<PeriodAggregate> = emptyList(),
    val records: RunningRecords = RunningRecords(),
    val hrZonePace: List<HrZonePacePoint> = emptyList(),
    val restingHr: List<TrendPoint> = emptyList(),
    val sleepHours: List<TrendPoint> = emptyList(),
    val trendWeeks: List<LocalDate> = emptyList(),
    val goal: GoalStatus? = null,
    val warning: LoadWarning? = null,
    val maxHr: Int = UserSettings().maxHr
)

@HiltViewModel
class ProgressViewModel @Inject constructor(
    private val repository: ProgressRepository,
    private val settingsStore: UserSettingsStore
) : ViewModel() {

    private data class Filters(val type: String?, val period: Period, val today: LocalDate)

    private data class Loaded(
        val activities: List<ProgressActivity>,
        val routes: Map<Long, List<TrackPoint>>,
        val restingDays: List<Pair<LocalDate, Double>>,
        val sleepNights: List<Pair<LocalDate, Double>>,
        val firstActivityDate: LocalDate?
    )

    private val zone: ZoneId = ZoneId.systemDefault()
    private val loaded = MutableStateFlow<Loaded?>(null)
    private val filters = MutableStateFlow(Filters(type = null, period = Period.WEEK, today = LocalDate.now(zone)))
    private val loading = MutableStateFlow(true)
    private val error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProgressUiState> = combine(
        loaded,
        filters,
        loading,
        error,
        settingsStore.settings
    ) { data, f, isLoading, err, settings ->
        if (data == null) {
            ProgressUiState(
                loading = isLoading,
                error = err,
                period = f.period,
                selectedType = f.type,
                maxHr = settings.maxHr
            )
        } else {
            buildState(data, f, settings)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgressUiState())

    /** Loads all activities, routes, resting HR days and sleep nights again. */
    fun refresh() {
        viewModelScope.launch {
            if (loaded.value == null) loading.value = true
            try {
                val data = repository.loadAll()
                error.value = null
                loaded.value = Loaded(
                    activities = data.activities,
                    routes = data.routes,
                    restingDays = data.restingDays,
                    sleepNights = data.sleepNights,
                    firstActivityDate = data.activities
                        .minOfOrNull { ProgressMath.localDate(it.startMs, zone) }
                )
                filters.update { it.copy(today = LocalDate.now(zone)) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                error.value = t.message ?: "Could not load progress data."
            } finally {
                loading.value = false
            }
        }
    }

    fun setPeriod(period: Period) {
        filters.update { it.copy(period = period) }
    }

    fun setType(type: String?) {
        filters.update { it.copy(type = type) }
    }

    private fun buildState(data: Loaded, f: Filters, settings: UserSettings): ProgressUiState {
        val types = data.activities.map { it.type }.distinct().sorted()
        val filtered = if (f.type == null) {
            data.activities
        } else {
            data.activities.filter { it.type == f.type }
        }
        val allSeries = ProgressMath.aggregates(filtered, f.period, zone, f.today)
        val maxBuckets = if (f.period == Period.WEEK) 12 else 6
        val volumeSeries = ProgressMath.lastBuckets(allSeries, maxBuckets)

        val runs = data.activities.filter { ProgressMath.isRunType(it.type) }
        val records = ProgressMath.runningRecords(runs, data.routes)

        val currentWeek = ProgressMath.weekStart(f.today)
        val trendWeeks = (ProgressMath.TREND_WEEKS - 1 downTo 0)
            .map { currentWeek.minusWeeks(it.toLong()) }
        val firstTrendWeek = trendWeeks.first()
        fun inTrendRange(week: LocalDate): Boolean =
            !week.isBefore(firstTrendWeek) && !week.isAfter(currentWeek)

        val hrZonePace = ProgressMath.weeklyPaceByHrZone(runs, settings.maxHr, zone)
            .filter { inTrendRange(it.weekStart) }
        val restingHr = ProgressMath.weeklyAverages(data.restingDays)
            .filter { inTrendRange(it.weekStart) }
        val sleepHours = ProgressMath.weeklyAverages(data.sleepNights)
            .filter { inTrendRange(it.weekStart) }
        val goal = ProgressMath.goalStatus(runs, settings.weeklyGoalKm, f.today, zone)
        val warning = ProgressMath.runningLoadWarning(runs, f.today, zone, data.firstActivityDate)

        return ProgressUiState(
            loading = false,
            error = null,
            types = types,
            selectedType = f.type,
            period = f.period,
            volumeSeries = volumeSeries,
            records = records,
            hrZonePace = hrZonePace,
            restingHr = restingHr,
            sleepHours = sleepHours,
            trendWeeks = trendWeeks,
            goal = goal,
            warning = warning,
            maxHr = settings.maxHr
        )
    }
}
