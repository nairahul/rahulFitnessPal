package com.personal.fitcoach.domain.report

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SanitizerTest {

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `coordinates become zero and personal keys are removed`() {
        val input = obj(
            """{"name":"Rahul","latitude":12.9716,"longitude":77.5946,"heartRate":72,"dateOfBirth":"1990-01-01"}"""
        )
        val clean = Sanitizer.sanitize(input)
        assertEquals(0, clean["latitude"]!!.jsonPrimitive.int)
        assertEquals(0, clean["longitude"]!!.jsonPrimitive.int)
        assertEquals(72, clean["heartRate"]!!.jsonPrimitive.int)
        assertFalse(clean.containsKey("name"))
        assertFalse(clean.containsKey("dateOfBirth"))
    }

    @Test
    fun `nested objects and arrays are sanitized`() {
        val input = obj(
            """{"sessions":[{"log":[{"nickname":"x","lat":1}],"route":[{"latitude":1.5,"longitude":2.5,"altitude":900.0}]}],"birthday":"2000-02-02"}"""
        )
        val clean = Sanitizer.sanitize(input)
        assertFalse(clean.containsKey("birthday"))
        val session = clean["sessions"]!!.jsonArray[0].jsonObject
        assertFalse(session.containsKey("lat"))
        val log = session["log"]!!.jsonArray[0].jsonObject
        assertFalse(log.containsKey("nickname"))
        assertEquals(1, log["lat"]!!.jsonPrimitive.int)
        val route = session["route"]!!.jsonArray[0].jsonObject
        assertEquals(0, route["latitude"]!!.jsonPrimitive.int)
        assertEquals(0, route["longitude"]!!.jsonPrimitive.int)
        assertEquals("900.0", (route["altitude"] as JsonPrimitive).content)
    }
}
