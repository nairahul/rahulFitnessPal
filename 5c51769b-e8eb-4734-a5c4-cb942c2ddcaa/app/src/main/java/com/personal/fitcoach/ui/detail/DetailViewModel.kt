package com.personal.fitcoach.ui.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.coach.CoachPromptBus
import com.personal.fitcoach.data.repo.ActivityDetail
import com.personal.fitcoach.data.repo.ActivityRepository
import com.personal.fitcoach.data.repo.UserNote
import com.personal.fitcoach.data.settings.UserSettings
import com.personal.fitcoach.data.settings.UserSettingsStore
import com.personal.fitcoach.domain.track.ActivityCharts
import com.personal.fitcoach.domain.track.KmSplit
import com.personal.fitcoach.domain.track.TrackAnalysis
import com.personal.fitcoach.domain.track.TrackSample
import com.personal.fitcoach.domain.track.ZoneSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Editable text of the notes card. */
data class NoteDraft(
    val title: String = "",
    val notes: String = "",
    val effort: Int? = null,
    val feeling: String? = null,
    val shoes: String = ""
)

data class DetailAnalysis(
    val splits: List<KmSplit> = emptyList(),
    val zones: ZoneSummary? = null,
    val charts: ActivityCharts? = null
)

data class DetailUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val activity: ActivityDetail? = null,
    val draft: NoteDraft = NoteDraft(),
    /** The note values that are stored; [draft] is different when the user changed something. */
    val savedNote: NoteDraft = NoteDraft(),
    val analysis: DetailAnalysis = DetailAnalysis(),
    val age: Int = UserSettings.DEFAULT_AGE,
    val maxHr: Int = UserSettings().maxHr,
    val maxHrIsOverride: Boolean = false,
    val saving: Boolean = false,
    val justSaved: Boolean = false,
    val message: String? = null
) {
    val noteDirty: Boolean get() = draft != savedNote
}

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
    private val settingsStore: UserSettingsStore,
    private val promptBus: CoachPromptBus
) : ViewModel() {

    private val activityId: Long = savedStateHandle.get<Long>("id") ?: -1L
    private var samples: List<TrackSample> = emptyList()

    private val _state = MutableStateFlow(DetailUiState())
    val state: StateFlow<DetailUiState> = _state.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            // Recalculate the heart rate zones when age or max HR changes in Settings.
            settingsStore.settings.collect { settings ->
                val zones = if (samples.isNotEmpty()) TrackAnalysis.zones(samples, settings.maxHr) else null
                _state.update { s ->
                    s.copy(
                        age = settings.age,
                        maxHr = settings.maxHr,
                        maxHrIsOverride = settings.usesOverride,
                        analysis = s.analysis.copy(zones = zones)
                    )
                }
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            try {
                val detail = repository.detail(activityId)
                if (detail == null) {
                    _state.update {
                        it.copy(loading = false, error = "This activity is not in the database.")
                    }
                    return@launch
                }
                samples = detail.samples
                val splits = TrackAnalysis.splits(detail.route, detail.type, detail.samples)
                val charts = TrackAnalysis.charts(detail.route, detail.type, detail.samples, detail.start, splits)
                val settings = settingsStore.settings.value
                val note = detail.note
                val draft = NoteDraft(
                    title = note?.title.orEmpty(),
                    notes = note?.notes.orEmpty(),
                    effort = note?.effort1to10,
                    feeling = note?.feeling,
                    shoes = note?.shoes.orEmpty()
                )
                _state.update {
                    it.copy(
                        loading = false,
                        error = null,
                        activity = detail,
                        draft = draft,
                        savedNote = draft,
                        analysis = DetailAnalysis(
                            splits = splits,
                            charts = charts,
                            zones = if (detail.samples.isNotEmpty()) {
                                TrackAnalysis.zones(detail.samples, settings.maxHr)
                            } else {
                                null
                            }
                        ),
                        age = settings.age,
                        maxHr = settings.maxHr,
                        maxHrIsOverride = settings.usesOverride
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update {
                    it.copy(loading = false, error = t.message ?: "Could not load this activity.")
                }
            }
        }
    }

    fun onTitleChange(value: String) = updateDraft { it.copy(title = value) }

    fun onNotesChange(value: String) = updateDraft { it.copy(notes = value) }

    fun onEffortChange(value: Int) = updateDraft { it.copy(effort = value.coerceIn(1, 10)) }

    fun onEffortClear() = updateDraft { it.copy(effort = null) }

    fun onFeelingChange(value: String) =
        updateDraft { it.copy(feeling = if (it.feeling == value) null else value) }

    fun onShoesChange(value: String) = updateDraft { it.copy(shoes = value) }

    private fun updateDraft(change: (NoteDraft) -> NoteDraft) {
        _state.update { it.copy(draft = change(it.draft), justSaved = false) }
    }

    fun saveNote() {
        val current = _state.value
        val activity = current.activity ?: return
        if (current.saving) return
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                val draft = current.draft
                repository.saveNote(
                    UserNote(
                        activityId = activity.id,
                        title = draft.title,
                        notes = draft.notes,
                        effort1to10 = draft.effort,
                        feeling = draft.feeling,
                        shoes = draft.shoes
                    )
                )
                _state.update {
                    val saved = it.draft.copy(
                        title = it.draft.title.trim(),
                        notes = it.draft.notes.trim(),
                        shoes = it.draft.shoes.trim()
                    )
                    it.copy(
                        saving = false,
                        draft = saved,
                        savedNote = saved,
                        justSaved = true,
                        message = "Note saved"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        saving = false,
                        message = "Could not save: ${t.message ?: "unknown error"}"
                    )
                }
            }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    /** Gives the Coach tab a question about this activity. The screen then opens the tab. */
    fun requestRunAnalysis() {
        val activity = _state.value.activity ?: return
        promptBus.request("Analyse this run: activity ID ${activity.id}.")
    }
}
