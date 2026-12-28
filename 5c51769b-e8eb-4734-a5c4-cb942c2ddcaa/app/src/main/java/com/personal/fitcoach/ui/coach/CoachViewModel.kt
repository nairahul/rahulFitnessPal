package com.personal.fitcoach.ui.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.coach.CoachChatMessage
import com.personal.fitcoach.data.coach.CoachChatRepository
import com.personal.fitcoach.data.coach.CoachChatRole
import com.personal.fitcoach.data.coach.CoachKeyStore
import com.personal.fitcoach.data.coach.CoachPromptBus
import com.personal.fitcoach.data.settings.UserSettingsStore
import com.personal.fitcoach.domain.coach.CoachEngine
import com.personal.fitcoach.domain.coach.CoachErrors
import com.personal.fitcoach.domain.coach.CoachSystemPrompt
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

data class CoachUiState(
    val loading: Boolean = true,
    val hasKey: Boolean = false,
    /** True after the user accepted the free-tier data notice. */
    val noticeAccepted: Boolean = false,
    val messages: List<CoachChatMessage> = emptyList(),
    val busy: Boolean = false,
    val progress: String = ""
) {
    val canType: Boolean get() = noticeAccepted && hasKey && !busy
}

@HiltViewModel
class CoachViewModel @Inject constructor(
    private val chatRepository: CoachChatRepository,
    private val keyStore: CoachKeyStore,
    private val engine: CoachEngine,
    private val settingsStore: UserSettingsStore,
    private val promptBus: CoachPromptBus
) : ViewModel() {

    private data class Local(val hasKey: Boolean = false, val busy: Boolean = false, val progress: String = "")

    private val local = MutableStateFlow(Local(hasKey = hasUsableKey()))

    val uiState: StateFlow<CoachUiState> = combine(
        chatRepository.observeMessages(),
        settingsStore.settings,
        local
    ) { messages, settings, current ->
        CoachUiState(
            loading = false,
            hasKey = current.hasKey,
            noticeAccepted = settings.coachNoticeAccepted,
            messages = messages,
            busy = current.busy,
            progress = current.progress
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CoachUiState())

    init {
        viewModelScope.launch {
            promptBus.pending.collect { question ->
                if (question != null) trySendPending(question)
            }
        }
    }

    /** Call when the screen opens or resumes: the key may have changed in Settings. */
    fun refreshKeyState() {
        local.update { it.copy(hasKey = hasUsableKey()) }
        promptBus.pending.value?.let { trySendPending(it) }
    }

    /** The user has read the notice about free-tier data. */
    fun acceptNotice() {
        settingsStore.setCoachNoticeAccepted(true)
        promptBus.pending.value?.let { trySendPending(it) }
    }

    private fun hasUsableKey(): Boolean = keyStore.hasKey() && keyStore.loadKey() != null

    /** Sends a question from the Detail screen when the coach is ready. */
    private fun trySendPending(question: String) {
        if (local.value.busy) return
        if (!settingsStore.settings.value.coachNoticeAccepted) return
        if (keyStore.loadKey() == null) {
            local.update { it.copy(hasKey = false) }
            return
        }
        promptBus.take()
        send(question)
    }

    fun send(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        if (local.value.busy) return
        if (!settingsStore.settings.value.coachNoticeAccepted) return
        val apiKey = keyStore.loadKey()
        if (apiKey == null) {
            local.update { it.copy(hasKey = false) }
            viewModelScope.launch {
                chatRepository.append(
                    role = CoachChatRole.MODEL,
                    text = "No API key is saved. Add your Google AI Studio key in Settings, then press Test key.",
                    isError = true
                )
            }
            return
        }
        viewModelScope.launch {
            local.update { it.copy(busy = true, progress = "Thinking...") }
            chatRepository.append(role = CoachChatRole.USER, text = text)
            try {
                val settings = settingsStore.settings.value
                val history = chatRepository.contents()
                val zone = ZoneId.systemDefault()
                val answer = engine.ask(
                    question = text,
                    history = history,
                    apiKey = apiKey,
                    primaryModel = settings.coachModelPrimary,
                    fallbackModel = settings.coachModelFallback,
                    systemPrompt = CoachSystemPrompt.build(LocalDate.now(zone), zone),
                    onProgress = { step -> local.update { it.copy(progress = step) } }
                )
                chatRepository.saveContents(answer.contents)
                chatRepository.append(role = CoachChatRole.MODEL, text = answer.text)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // The history is saved only after a good answer, so a failed turn changes nothing.
                chatRepository.append(
                    role = CoachChatRole.MODEL,
                    text = CoachErrors.userMessage(t),
                    isError = true
                )
            } finally {
                local.update { it.copy(busy = false, progress = "") }
            }
        }
    }

    fun clearChat() {
        if (local.value.busy) return
        viewModelScope.launch { chatRepository.clear() }
    }
}
