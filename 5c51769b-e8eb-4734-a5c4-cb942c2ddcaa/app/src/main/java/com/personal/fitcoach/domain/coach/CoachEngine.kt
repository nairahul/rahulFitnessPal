package com.personal.fitcoach.domain.coach

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.ZoneId

/** Gemini REST errors and offline failures. */
class GeminiHttpException(
    val code: Int,
    val status: String?,
    val detail: String
) : Exception("Gemini HTTP $code: $detail") {
    val rateLimited: Boolean get() = code == 429

    val badKey: Boolean
        get() = code == 401 || code == 403 || status == "UNAUTHENTICATED" ||
            detail.contains("API key", ignoreCase = true)

    val modelNotFound: Boolean get() = code == 404 || status == "NOT_FOUND"

    /** True when the rate limit is about the plan quota (billing), not a short burst limit. */
    val quotaExhausted: Boolean
        get() = code == 429 && (
            detail.contains("billing", ignoreCase = true) ||
                detail.contains("current quota", ignoreCase = true) ||
                detail.contains("free_tier", ignoreCase = true) ||
                detail.contains("free tier", ignoreCase = true)
            )
}

class GeminiOfflineException(cause: Throwable) :
    Exception(cause.message ?: "No internet connection", cause)

/** Gemini REST client. [body] is the full generateContent request JSON. */
interface GeminiApi {
    suspend fun generateContent(model: String, apiKey: String, body: JsonObject): JsonObject

    /** GET /v1beta/models/{model}. Used by "Test key". */
    suspend fun getModel(model: String, apiKey: String): JsonObject
}

/** The system prompt for the coach, used as written. */
object CoachSystemPrompt {
    const val TEMPLATE =
        "You are my running and fitness coach. Today is {date}; time zone {zone}. " +
            "Get every figure from the tools and state the dates you used. If data is missing, say so. " +
            "For run analysis give: 1) what happened, with numbers, 2) likely reasons, labelled as inference, " +
            "3) up to 3 specific things to try next. Compare with similar runs before judging. " +
            "Do not diagnose medical conditions. For chest pain, fainting or unusual heart readings, " +
            "tell me to see a doctor. Be concise."

    fun build(today: LocalDate, zone: ZoneId): String =
        TEMPLATE.replace("{date}", today.toString()).replace("{zone}", zone.id)
}

/** One finished coach turn. [contents] is the new full chat history for the next request. */
data class CoachAnswer(
    val text: String,
    val contents: JsonArray,
    val usedModel: String,
    val toolRounds: Int
)

/**
 * Runs one coach question against Gemini with function calling.
 *
 * - At most [MAX_TOOL_ROUNDS] tool rounds per question. After that the model is called once
 *   more with tools disabled, so it must answer in text.
 * - The model's `content` object (all parts, thought signatures included) goes back into
 *   `contents` unchanged.
 * - On a rate-limit error (HTTP 429), it retries once with the fallback model.
 * - The key goes only into the request. It is never logged or put into an exception message.
 */
class CoachEngine(
    private val api: GeminiApi,
    private val tools: CoachToolRunner
) {
    suspend fun ask(
        question: String,
        history: JsonArray,
        apiKey: String,
        primaryModel: String,
        fallbackModel: String,
        systemPrompt: String,
        onProgress: (String) -> Unit = {}
    ): CoachAnswer {
        val contents = ArrayList<JsonElement>(history.size + 2)
        contents.addAll(history)
        contents += buildJsonObject {
            put("role", "user")
            putJsonArray("parts") { add(buildJsonObject { put("text", question) }) }
        }

        var model = primaryModel
        var usedFallback = false
        var rounds = 0

        while (true) {
            val allowTools = rounds < MAX_TOOL_ROUNDS
            val request = buildRequest(systemPrompt, contents, allowTools)
            val response = try {
                api.generateContent(model, apiKey, request)
            } catch (e: GeminiHttpException) {
                if (e.rateLimited && !usedFallback && fallbackModel.isNotBlank() && fallbackModel != model) {
                    usedFallback = true
                    model = fallbackModel
                    onProgress("Rate limit reached. Retrying once with $fallbackModel")
                    continue
                }
                throw e
            }

            val content = response["content"] as? JsonObject
                ?: throw IllegalStateException("Gemini returned no message content.")
            val parts = content["parts"] as? JsonArray ?: JsonArray(emptyList())

            // The model content goes back exactly as received (thought signatures included).
            val modelContent = if (content.containsKey("role")) {
                content
            } else {
                JsonObject(content + ("role" to JsonPrimitive("model")))
            }
            contents += modelContent

            val calls = parts.mapNotNull { element ->
                val part = element as? JsonObject ?: return@mapNotNull null
                val call = part["functionCall"] as? JsonObject ?: return@mapNotNull null
                val name = call["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                ToolCall(
                    name = name,
                    args = call["args"] as? JsonObject ?: JsonObject(emptyMap()),
                    id = call["id"]?.jsonPrimitive?.contentOrNull
                )
            }

            if (calls.isEmpty()) {
                return CoachAnswer(
                    text = answerText(parts),
                    contents = JsonArray(contents),
                    usedModel = model,
                    toolRounds = rounds
                )
            }
            if (!allowTools) {
                // The model should not call tools when they are disabled. Return what we have.
                return CoachAnswer(
                    text = "I could not finish the answer in $MAX_TOOL_ROUNDS tool rounds. Please ask a narrower question.",
                    contents = JsonArray(contents),
                    usedModel = model,
                    toolRounds = rounds
                )
            }

            val responseParts = buildJsonArray {
                for (call in calls) {
                    val result = tools.execute(call.name, call.args)
                    add(
                        buildJsonObject {
                            putJsonObject("functionResponse") {
                                put("name", call.name)
                                if (call.id != null) put("id", call.id)
                                put("response", result)
                            }
                        }
                    )
                }
            }
            contents += buildJsonObject {
                put("role", "user")
                put("parts", responseParts)
            }
            rounds++
            onProgress("Tool round $rounds of $MAX_TOOL_ROUNDS")
        }
    }

    private fun buildRequest(systemPrompt: String, contents: List<JsonElement>, allowTools: Boolean): JsonObject =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", systemPrompt) }) }
            }
            putJsonArray("contents") { contents.forEach { add(it) } }
            if (allowTools) {
                putJsonArray("tools") {
                    add(buildJsonObject { put("functionDeclarations", JsonArray(CoachToolDefinitions.declarations)) })
                }
                putJsonObject("toolConfig") {
                    putJsonObject("functionCallingConfig") { put("mode", "AUTO") }
                }
            }
            putJsonObject("generationConfig") {
                put("maxOutputTokens", MAX_OUTPUT_TOKENS)
            }
        }

    private fun answerText(parts: JsonArray): String {
        val text = parts.mapNotNull { element ->
            val part = element as? JsonObject ?: return@mapNotNull null
            // Thought parts are not part of the answer.
            if (part["thought"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            part["text"]?.jsonPrimitive?.contentOrNull
        }.joinToString("").trim()
        return text.ifBlank { "The coach did not return an answer." }
    }

    private data class ToolCall(val name: String, val args: JsonObject, val id: String?)

    companion object {
        const val MAX_TOOL_ROUNDS = 6
        const val MAX_OUTPUT_TOKENS = 4096
    }
}
