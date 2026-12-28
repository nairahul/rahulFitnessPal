package com.personal.fitcoach.domain.report

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FieldCounterTest {

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `nested and array fields are counted with full paths per record`() {
        val counter = FieldCounter()
        counter.addRecord(obj("""{"heartRate":70,"source":{"appId":"a"}}"""))
        counter.addRecord(
            obj("""{"heartRate":75,"log":[{"heartRate":80},{"heartRate":90,"cadence":85}]}""")
        )
        val usages = counter.usages()
        assertEquals(listOf("heartRate", "source.appId", "log[].heartRate", "log[].cadence"), usages.map { it.path })
        assertEquals(2, usages.first { it.path == "heartRate" }.populated)
        assertEquals(1, usages.first { it.path == "source.appId" }.populated)
        // array entries are counted per element: two log entries in record 2 have heartRate
        assertEquals(2, usages.first { it.path == "log[].heartRate" }.populated)
        assertEquals(1, usages.first { it.path == "log[].cadence" }.populated)
    }

    @Test
    fun `nulls and empty arrays produce no field entries`() {
        val counter = FieldCounter()
        counter.addRecord(
            buildJsonObject {
                put("a", JsonNull)
                put("b", buildJsonArray { })
                put("c", 1)
            }
        )
        val usages = counter.usages()
        assertEquals(listOf("c"), usages.map { it.path })
        assertNull(usages.firstOrNull { it.path == "a" })
    }
}
