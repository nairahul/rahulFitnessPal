package com.personal.fitcoach.data.coach

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Carries a question from another screen (the "Analyse this run" button on Detail)
 * to the Coach tab. The Coach screen takes the question when it is ready.
 */
@Singleton
class CoachPromptBus @Inject constructor() {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun request(question: String) {
        _pending.value = question
    }

    /** Returns the pending question and clears it. */
    fun take(): String? {
        val value = _pending.value
        _pending.value = null
        return value
    }
}
