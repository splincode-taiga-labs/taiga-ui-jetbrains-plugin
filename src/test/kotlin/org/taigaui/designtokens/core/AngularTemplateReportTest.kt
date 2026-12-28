package org.taigaui.designtokens.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AngularTemplateReportTest {
    @Test
    fun `malformed findings cannot enter template review`() {
        for (finding in listOf(
            "null",
            "{}",
            validFinding.replace("\"start\":1", "\"start\":\"1\""),
            validFinding.replace("\"end\":5", "\"end\":0"),
            validFinding.replace("\"message\":\"Missing marker\"", "\"message\":[]"),
            validFinding.dropLast(1) + ",\"edit\":null}",
        )) {
            rejected(report("findings", "[$finding]"))
        }
        accepted(report("findings", "[$validFinding]"))
        accepted(report("findings", "[$editableFinding]"))
    }

    @Test
    fun `malformed skipped entries cannot enter template review`() {
        for (gap in listOf(
            "null",
            "{}",
            """{"file":"","reason":[]}""",
            """{"file":"","reason":"gap","symbol":{}}""",
            """{"file":"","reason":"gap","start":1}""",
        )) {
            rejected(report("incomplete", skipped = "[$gap]"))
        }
        accepted(report("incomplete", skipped = "[$validGap]"))
    }

    @Test
    fun `incomplete report cannot authorize an edit`() {
        rejected(report("incomplete", "[$editableFinding]", "[$validGap]"))
        accepted(report("incomplete", "[$validFinding]", "[$validGap]"))
    }

    @Test
    fun `malformed integration versions cannot enter template review`() {
        for (integrations in listOf("[]", """{"webmcp":{}}""", """{"playwright":false}""")) {
            rejected(report("clean", integrations = integrations))
        }
        accepted(report("clean", integrations = """{"playwright":"1.6.0","webmcp":null}"""))
    }

    @Test
    fun `report rejects malformed utf8 and a nonzero worker exit`() {
        val clean = report("clean").encodeToByteArray()
        val malformed = clean + byteArrayOf(0xC3.toByte(), 0x28)
        for (result in listOf(readTemplateReport(0, malformed), readTemplateReport(1, clean))) {
            assertEquals("incomplete", result["status"].toString().trim('"'))
            assertEquals("[]", result["findings"].toString())
        }
    }

    private fun report(
        status: String,
        findings: String = "[]",
        skipped: String = "[]",
        integrations: String = """{"playwright":null,"webmcp":null}""",
    ): String =
        """{"schemaVersion":1,"status":"$status","analyzed":1,"partial":${status == "incomplete"},"findings":$findings,"skipped":$skipped,"integrations":$integrations}"""

    private fun read(content: String): JsonObject = readTemplateReport(0, content.encodeToByteArray())

    private fun rejected(content: String) {
        val report = read(content)
        assertEquals("incomplete", report["status"].toString().trim('"'))
        assertEquals("[]", report["findings"].toString())
        assertEquals(true, report["skipped"].toString().contains("node_unavailable"))
    }

    private fun accepted(content: String) {
        assertEquals(Json.parseToJsonElement(content).jsonObject, read(content))
    }

    private val validFinding =
        """{"file":"app.ts","start":1,"end":5,"id":"TaigaSelectMissingNew","message":"Missing marker","contract":{}}"""
    private val editableFinding =
        validFinding.dropLast(1) + ""","edit":{"offset":5,"insert":" new","hash":"${"a".repeat(64)}"}}"""
    private val validGap = """{"file":"","reason":"unresolved_contract"}"""
}
