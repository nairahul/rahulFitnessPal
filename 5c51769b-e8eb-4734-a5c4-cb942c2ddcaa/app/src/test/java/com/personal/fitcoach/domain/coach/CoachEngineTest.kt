package com.personal.fitcoach.domain.coach

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

/** Tests for the tool-call loop of [CoachEngine] with a fake Gemini API. */
class CoachEngineTest {

    private class FakeGemini(
        private val handler: (String, JsonObject) -> JsonObject
    ) : GeminiApi {
        val models = mutableListOf<String>()
        val bodies = mutableListOf<JsonObject>()
        val apiKeys = mutableListOf<String>()

        override suspend fun generateContent(model: String, apiKey: String, body: JsonObject): JsonObject {
            models += model
            bodies += body
            apiKeys += apiKey
            return handler(model, body)
        }

        override suspend fun getModel(model: String, apiKey: String): JsonObject =
            buildJsonObject { put("name", "models/$model") }
    }

    private class FakeTools : CoachToolRunner {
        val calls = mutableListOf<Pair<String, JsonObject>>()

        override suspend fun execute(name: String, args: JsonObject): JsonObject {
            calls += name to args
            return buildJsonObject {
                put("ok", true)
                put("tool", name)
            }
        }
    }

    private fun textResponse(text: String): JsonObject = buildJsonObject {
        putJsonObject("content") {
            put("role", "model")
            putJsonArray("parts") { add(buildJsonObject { put("text", text) }) }
        }
    }

    private fun str(element: Any?): String = (element as JsonPrimitive).content

    private val prompt = CoachSystemPrompt.build(LocalDate.of(2026, 12, 28), ZoneOffset.UTC)

    private fun ask(
        gemini: FakeGemini,
        tools: CoachToolRunner,
        history: JsonArray = JsonArray(emptyList()),
        primary: String = "gemini-4-hydrogen",
        fallback: String = "gemini-3.1-flash-lite",
        progress: (String) -> Unit = {}
    ): CoachAnswer = runBlocking {
        CoachEngine(api = gemini, tools = tools).ask(
            question = "What was my longest run and when?",
            history = history,
            apiKey = "SECRET-KEY",
            primaryModel = primary,
            fallbackModel = fallback,
            systemPrompt = prompt,
            onProgress = progress
        )
    }

    @Test
    fun systemPromptIsUsedAsWritten() {
        val expected = "You are my running and fitness coach. Today is 2026-12-28; time zone Z. " +
            "Get every figure from the tools and state the dates you used. If data is missing, say so. " +
            "For run analysis give: 1) what happened, with numbers, 2) likely reasons, labelled as inference, " +
            "3) up to 3 specific things to try next. Compare with similar runs before judging. " +
            "Do not diagnose medical conditions. For chest pain, fainting or unusual heart readings, " +
            "tell me to see a doctor. Be concise."
        assertEquals(expected, prompt)
        assertEquals(expected, CoachSystemPrompt.TEMPLATE
            .replace("{date}", "2026-12-28")
            .replace("{zone}", "Z"))
    }

    @Test
    fun toolResultGoesBackWithTheModelPartsUnchanged() {
        val firstContent = buildJsonObject {
            put("role", "model")
            putJsonArray("parts") {
                add(
                    buildJsonObject {
                        putJsonObject("functionCall") {
                            put("name", "get_records")
                            put("args", buildJsonObject { })
                            put("id", "call_1")
                        }
                        put("thoughtSignature", "SIG-ONE")
                    }
                )
                add(
                    buildJsonObject {
                        put("text", "I will check the records.")
                        put("thought", true)
                        put("thoughtSignature", "SIG-TWO")
                    }
                )
            }
        }
        val gemini = FakeGemini { _, body ->
            if (body["contents"].let { it as JsonArray }.size <= 2) {
                buildJsonObject { put("content", firstContent) }
            } else {
                textResponse("Your longest run was 12.0 km on 2026-02-18.")
            }
        }
        val tools = FakeTools()
        val steps = mutableListOf<String>()

        val answer = ask(gemini, tools, progress = { steps += it })

        assertEquals("Your longest run was 12.0 km on 2026-02-18.", answer.text)
        assertEquals("gemini-4-hydrogen", answer.usedModel)
        assertEquals(1, answer.toolRounds)
        assertEquals(2, gemini.bodies.size)
        assertEquals(1, tools.calls.size)
        assertEquals("get_records", tools.calls[0].first)

        // The key goes only into the request, not into the body.
        assertEquals("SECRET-KEY", gemini.apiKeys[0])
        assertFalse(gemini.bodies[0].toString().contains("SECRET-KEY"))
        assertFalse(gemini.bodies[1].toString().contains("SECRET-KEY"))

        // First request: system prompt, question and the seven tools.
        val first = gemini.bodies[0]
        val systemText = first["systemInstruction"].let { it as JsonObject }["parts"].let { it as JsonArray }
            .let { str((it[0] as JsonObject)["text"]) }
        assertEquals(prompt, systemText)
        val declarations = first["tools"].let { it as JsonArray }[0].let { it as JsonObject }["functionDeclarations"] as JsonArray
        assertEquals(7, declarations.size)
        assertNotNull(first["generationConfig"])

        // Second request: the model content from the first response is unchanged.
        val contents = gemini.bodies[1]["contents"] as JsonArray
        assertEquals(3, contents.size)
        val userTurn = contents[0] as JsonObject
        assertEquals("user", str(userTurn["role"]))
        assertEquals("What was my longest run and when?", str((userTurn["parts"] as JsonArray)[0].let { (it as JsonObject)["text"] }))
        val modelTurn = contents[1] as JsonObject
        assertEquals("model", str(modelTurn["role"]))
        assertEquals(
            "the model parts (with thought signatures) must be sent back unchanged",
            firstContent["parts"].toString(),
            modelTurn["parts"].toString()
        )
        assertEquals("SIG-ONE", str(((modelTurn["parts"] as JsonArray)[0] as JsonObject)["thoughtSignature"]))
        assertEquals("SIG-TWO", str(((modelTurn["parts"] as JsonArray)[1] as JsonObject)["thoughtSignature"]))

        // The tool result is a user turn with a functionResponse that matches the call id.
        val toolTurn = contents[2] as JsonObject
        assertEquals("user", str(toolTurn["role"]))
        val responsePart = (toolTurn["parts"] as JsonArray)[0] as JsonObject
        val functionResponse = responsePart["functionResponse"] as JsonObject
        assertEquals("get_records", str(functionResponse["name"]))
        assertEquals("call_1", str(functionResponse["id"]))
        assertEquals("""{"ok":true,"tool":"get_records"}""", functionResponse["response"].toString())

        // The returned history is the request history plus the final model answer,
        // and it keeps the signatures for the next question.
        assertEquals(4, answer.contents.size)
        for (i in 0 until 3) {
            assertEquals(contents[i].toString(), answer.contents[i].toString())
        }
        assertEquals(
            "Your longest run was 12.0 km on 2026-02-18.",
            str(((answer.contents[3] as JsonObject)["parts"] as JsonArray)[0].let { (it as JsonObject)["text"] })
        )
        assertTrue(answer.contents.toString().contains("SIG-ONE"))
        assertTrue(steps.any { it.contains("round 1") })
    }

    @Test
    fun historyFromThePreviousTurnIsSentAgain() {
        val previous = buildJsonArray {
            add(
                buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { add(buildJsonObject { put("text", "Hello") }) }
                }
            )
            add(
                buildJsonObject {
                    put("role", "model")
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", "Hi! Ask me about your runs."); put("thoughtSignature", "SIG-OLD") })
                    }
                }
            )
        }
        val gemini = FakeGemini { _, _ -> textResponse("Answer") }
        val answer = ask(gemini, FakeTools(), history = previous)
        assertEquals("Answer", answer.text)
        val contents = gemini.bodies[0]["contents"] as JsonArray
        assertEquals(3, contents.size)
        assertEquals(previous[0].toString(), contents[0].toString())
        assertEquals(previous[1].toString(), contents[1].toString())
        assertEquals(4, answer.contents.size)
    }

    @Test
    fun atMostSixToolRoundsThenToolsAreDisabled() {
        var toolIndex = 0
        val gemini = FakeGemini { _, body ->
            if (body["tools"] == null && body["toolConfig"] == null) {
                textResponse("Final answer after the tool rounds.")
            } else {
                toolIndex++
                buildJsonObject {
                    put("role", "model")
                    putJsonArray("parts") {
                        add(
                            buildJsonObject {
                                putJsonObject("functionCall") {
                                    put("name", "get_activity")
                                    put("args", buildJsonObject { put("id", toolIndex) })
                                    put("id", "c$toolIndex")
                                }
                                put("thoughtSignature", "SIG-$toolIndex")
                            }
                        )
                    }
                }.let { content -> buildJsonObject { put("content", content) } }
            }
        }
        val tools = FakeTools()

        val answer = ask(gemini, tools)

        assertEquals("Final answer after the tool rounds.", answer.text)
        assertEquals(6, answer.toolRounds)
        assertEquals(6, tools.calls.size)
        assertEquals(7, gemini.bodies.size)
        for (i in 0 until 6) {
            assertNotNull("round ${i + 1} must allow tools", gemini.bodies[i]["tools"])
            assertEquals("get_activity", tools.calls[i].first)
            assertEquals(i + 1, (tools.calls[i].second["id"] as JsonPrimitive).content.toInt())
        }
        assertNull("the 7th request must not allow tools", gemini.bodies[6]["tools"])
        assertNull(gemini.bodies[6]["toolConfig"])
        // 1 question + 6 * (model + tool result) + 1 final model answer.
        val finalContents = gemini.bodies[6]["contents"] as JsonArray
        assertEquals(13, finalContents.size)
        assertEquals(14, answer.contents.size)
        // Each functionResponse carries the id of its call.
        val lastToolTurn = finalContents[12] as JsonObject
        val lastResponse = ((lastToolTurn["parts"] as JsonArray)[0] as JsonObject)["functionResponse"] as JsonObject
        assertEquals("c6", str(lastResponse["id"]))
        // All six model parts are still in the history unchanged, with signatures.
        for (i in 0 until 6) {
            val modelTurn = finalContents[1 + i * 2] as JsonObject
            val signature = ((modelTurn["parts"] as JsonArray)[0] as JsonObject)["thoughtSignature"]
            assertEquals("SIG-${i + 1}", str(signature))
        }
    }

    @Test
    fun rateLimitRetriesOnceWithTheFallbackModel() {
        val gemini = FakeGemini { model, _ ->
            if (model == "gemini-4-hydrogen") {
                throw GeminiHttpException(429, "RESOURCE_EXHAUSTED", "Resource has been exhausted (e.g. check quota).")
            }
            textResponse("Fallback answer")
        }
        val answer = ask(gemini, FakeTools())
        assertEquals("Fallback answer", answer.text)
        assertEquals("gemini-3.1-flash-lite", answer.usedModel)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.1-flash-lite"), gemini.models)
        assertEquals(2, gemini.bodies.size)
        // The fallback request has the same question and the same tools.
        assertEquals(
            gemini.bodies[0]["contents"].toString(),
            gemini.bodies[1]["contents"].toString()
        )
        assertNotNull(gemini.bodies[1]["tools"])
    }

    @Test
    fun rateLimitRetriesOnlyOnceAndTheSecondErrorIsReported() {
        val gemini = FakeGemini { _, _ ->
            throw GeminiHttpException(429, "RESOURCE_EXHAUSTED", "Resource has been exhausted (e.g. check quota).")
        }
        try {
            ask(gemini, FakeTools())
            fail("expected the second rate limit error to reach the caller")
        } catch (e: GeminiHttpException) {
            assertEquals(429, e.code)
        }
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.1-flash-lite"), gemini.models)
    }

    @Test
    fun nonRateLimitErrorsAreNotRetried() {
        val gemini = FakeGemini { _, _ ->
            throw GeminiHttpException(400, "INVALID_ARGUMENT", "API key not valid. Please pass a valid API key.")
        }
        try {
            ask(gemini, FakeTools())
            fail("expected the bad key error")
        } catch (e: GeminiHttpException) {
            assertEquals(400, e.code)
            assertTrue(e.badKey)
        }
        assertEquals(1, gemini.models.size)
    }

    @Test
    fun thoughtPartsAreNotPartOfTheAnswer() {
        val gemini = FakeGemini { _, _ ->
            buildJsonObject {
                putJsonObject("content") {
                    put("role", "model")
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", "Internal reasoning."); put("thought", true) })
                        add(buildJsonObject { put("text", "You ran 10.0 km on 2026-02-09.") })
                    }
                }
            }
        }
        val answer = ask(gemini, FakeTools())
        assertEquals("You ran 10.0 km on 2026-02-09.", answer.text)
        assertEquals(0, answer.toolRounds)
    }

    @Test
    fun errorMessagesAreClear() {
        val badKey = GeminiHttpException(
            400, "INVALID_ARGUMENT", "API key not valid. Please pass a valid API key."
        )
        assertTrue(CoachErrors.userMessage(badKey).contains("API key"))
        assertTrue(CoachErrors.userMessage(badKey).contains("Settings"))
        assertEquals("API key rejected", CoachErrors.shortMessage(badKey))

        val quota = GeminiHttpException(
            429, "RESOURCE_EXHAUSTED", "You exceeded your current quota, please check your plan and billing details."
        )
        assertTrue(CoachErrors.userMessage(quota).contains("quota"))
        assertEquals("quota used up", CoachErrors.shortMessage(quota))

        val burst = GeminiHttpException(429, "RESOURCE_EXHAUSTED", "Resource has been exhausted.")
        assertTrue(CoachErrors.userMessage(burst).contains("rate-limiting"))
        assertEquals("rate limited", CoachErrors.shortMessage(burst))

        val missing = GeminiHttpException(404, "NOT_FOUND", "models/old-model is not found for API version v1beta")
        assertTrue(CoachErrors.userMessage(missing).contains("model ID"))
        assertEquals("model not found", CoachErrors.shortMessage(missing))

        val offline = GeminiOfflineException(IOException("Unable to resolve host"))
        assertTrue(CoachErrors.userMessage(offline).contains("No internet"))
        assertEquals("no internet", CoachErrors.shortMessage(offline))

        assertFalse(CoachErrors.userMessage(badKey).contains("SECRET"))
    }
}
