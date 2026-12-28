package com.personal.fitcoach.data.coach

import com.personal.fitcoach.domain.coach.GeminiApi
import com.personal.fitcoach.domain.coach.GeminiHttpException
import com.personal.fitcoach.domain.coach.GeminiOfflineException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemini REST client (`generativelanguage.googleapis.com/v1beta`).
 * The key goes in the `x-goog-api-key` header only. It is never logged or added to errors.
 */
@Singleton
class RestGeminiApi @Inject constructor() : GeminiApi {

    override suspend fun generateContent(model: String, apiKey: String, body: JsonObject): JsonObject =
        withContext(Dispatchers.IO) {
            val url = "$BASE_URL/models/$model:generateContent"
            val result = try {
                httpRequest(
                    url = url,
                    method = "POST",
                    headers = mapOf(
                        "x-goog-api-key" to apiKey,
                        "Content-Type" to "application/json; charset=utf-8"
                    ),
                    body = body.toString()
                )
            } catch (e: IOException) {
                throw GeminiOfflineException(e)
            }
            val json = parseObject(result.body)
            if (result.code !in 200..299) throw httpException(result.code, json)
            json ?: throw GeminiHttpException(result.code, "INVALID_RESPONSE", "Gemini returned an empty or invalid response.")
        }

    override suspend fun getModel(model: String, apiKey: String): JsonObject = withContext(Dispatchers.IO) {
        val url = "$BASE_URL/models/$model"
        val result = try {
            httpRequest(url = url, method = "GET", headers = mapOf("x-goog-api-key" to apiKey), body = null)
        } catch (e: IOException) {
            throw GeminiOfflineException(e)
        }
        val json = parseObject(result.body)
        if (result.code !in 200..299) throw httpException(result.code, json)
        json ?: throw GeminiHttpException(result.code, "INVALID_RESPONSE", "Gemini returned an empty or invalid response.")
    }

    private fun parseObject(body: String): JsonObject? = try {
        Json.parseToJsonElement(body) as? JsonObject
    } catch (_: Throwable) {
        null
    }

    private fun httpException(code: Int, json: JsonObject?): GeminiHttpException {
        val error = json?.get("error") as? JsonObject
        val status = (error?.get("status") as? JsonPrimitive)?.contentOrNull
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull ?: "HTTP $code"
        return GeminiHttpException(code, status, message)
    }

    private companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    }
}
