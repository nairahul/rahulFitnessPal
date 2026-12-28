package com.personal.fitcoach.domain.report

import com.personal.fitcoach.domain.FieldUsage
import com.personal.fitcoach.domain.Highlight
import com.personal.fitcoach.domain.PermissionState
import com.personal.fitcoach.domain.ProbeSnapshot
import com.personal.fitcoach.domain.SampleRecord
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.SourceReport
import com.personal.fitcoach.domain.SourceStatus
import com.personal.fitcoach.domain.TypeReport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportJsonTest {

    private val snapshot = ProbeSnapshot(
        generatedAtMs = 1798300000000L,
        zoneId = "Asia/Kolkata",
        zoneOffsetMinutes = 330,
        days = 30,
        reports = listOf(
            SourceReport(
                source = SourceId.SAMSUNG_HEALTH,
                status = SourceStatus.READY,
                statusTitle = "Permissions granted",
                types = listOf(
                    TypeReport(
                        key = "exercise",
                        label = "Exercise",
                        permission = PermissionState.GRANTED,
                        readSupported = true,
                        recordCount = 2,
                        firstStartMs = 1798000000000L,
                        lastEndMs = 1798200000000L,
                        fields = listOf(FieldUsage("distanceM", 2)),
                        devices = listOf("Galaxy Fit3"),
                        highlights = listOf(
                            Highlight("date", "2026-12-24"),
                            Highlight("hasRoutePoints", "false"),
                            Highlight("hasCadence", "true")
                        ),
                        sample = SampleRecord("Latest exercise session", Json.parseToJsonElement("""{"distanceM":1200}""").jsonObject)
                    ),
                    TypeReport(
                        key = "sleep",
                        label = "Sleep",
                        permission = PermissionState.REFUSED,
                        readSupported = true,
                        error = "Permission refused"
                    )
                )
            )
        )
    )

    @Test
    fun `encoded report has all sections and one sample per type`() {
        val text = ReportJson.encode(snapshot)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("RahulFitnessPal", root["app"]!!.jsonPrimitive.content)
        assertEquals(330, root["zoneOffsetMinutes"]!!.jsonPrimitive.int)
        val sources = root["sources"]!!.jsonArray
        assertEquals(1, sources.size)
        val source = sources[0].jsonObject
        assertEquals("samsung_health", source["source"]!!.jsonPrimitive.content)
        assertEquals("READY", source["status"]!!.jsonPrimitive.content)
        val types = source["types"]!!.jsonArray
        assertEquals(2, types.size)
        val exercise = types[0].jsonObject
        assertEquals(2, exercise["recordCount"]!!.jsonPrimitive.int)
        assertEquals("false", exercise["highlights"]!!.jsonObject["hasRoutePoints"]!!.jsonPrimitive.content)
        assertEquals(1200, exercise["sample"]!!.jsonObject["distanceM"]!!.jsonPrimitive.int)
        val sleep = types[1].jsonObject
        assertEquals("REFUSED", sleep["permission"]!!.jsonPrimitive.content)
        assertFalse(sleep.containsKey("sample"))
        assertTrue(text.contains("\n"))
    }

    @Test
    fun `snapshot refused types lists refused entries only`() {
        val refused = snapshot.refusedTypes
        assertEquals(1, refused.size)
        assertEquals(SourceId.SAMSUNG_HEALTH, refused[0].first)
        assertEquals("sleep", refused[0].second.key)
    }

    @Test
    fun `problem statuses exclude ready and needs permission`() {
        assertFalse(ReportJson.isProblem(SourceStatus.READY))
        assertFalse(ReportJson.isProblem(SourceStatus.NEEDS_PERMISSION))
        assertTrue(ReportJson.isProblem(SourceStatus.MISSING))
        assertTrue(ReportJson.isProblem(SourceStatus.DEVELOPER_MODE_OFF))
    }
}
