package com.personal.fitcoach.domain.coach

/** Clear messages for the chat screen and for "Test key". */
object CoachErrors {
    fun userMessage(t: Throwable): String = when {
        t is GeminiOfflineException ->
            "No internet connection. Connect to the internet and try again."
        t is GeminiHttpException && t.badKey ->
            "The Gemini API key was rejected. Open Settings, check the key and press Test key."
        t is GeminiHttpException && t.modelNotFound ->
            "A Gemini model ID was not found. Check the model IDs in Settings."
        t is GeminiHttpException && t.quotaExhausted ->
            "The Gemini quota is used up. Check your plan and billing in Google AI Studio, or try again after the quota resets."
        t is GeminiHttpException && t.rateLimited ->
            "Gemini is rate-limiting requests right now. Wait a minute and try again."
        t is GeminiHttpException ->
            "The Gemini request failed (HTTP ${t.code}): ${t.detail.take(200)}"
        else ->
            "Something went wrong: ${t.message ?: t.javaClass.simpleName}"
    }

    fun shortMessage(t: Throwable): String = when {
        t is GeminiOfflineException -> "no internet"
        t is GeminiHttpException && t.badKey -> "API key rejected"
        t is GeminiHttpException && t.modelNotFound -> "model not found"
        t is GeminiHttpException && t.quotaExhausted -> "quota used up"
        t is GeminiHttpException && t.rateLimited -> "rate limited"
        t is GeminiHttpException -> "HTTP ${t.code}"
        else -> t.message?.take(80) ?: "error"
    }
}
