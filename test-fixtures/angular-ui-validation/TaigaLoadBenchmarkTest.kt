package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.benchmarkValidation
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.nio.file.Path

class TaigaLoadBenchmarkTest : TaigaMcpTestCase() {
    fun testBenchmarkThousandComponents() {
        val settings = service<TaigaDesignTokensSettings>()
        val previous = settings.networkMode
        try {
            settings.networkMode = TaigaNetworkMode.OFFLINE_ONLY
            val before = NetworkRequestDiagnostics.snapshot()
            measureApp()
            assertEquals(before, NetworkRequestDiagnostics.snapshot())
        } finally {
            settings.networkMode = previous
        }
    }

    private fun measureApp() {
        val fixture = Path.of(requireNotNull(System.getenv("VALIDATION_FIXTURE")))
        VfsRootAccess.allowRootAccess(testRootDisposable, fixture.toString())
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val app = root.toNioPath().resolve("app")
        fixture.resolve("build/load").toFile().copyRecursively(app.toFile())
        Files.copy(fixture.resolve("package.json"), app.resolve("package.json"))
        Files.createSymbolicLink(app.resolve("node_modules"), fixture.resolve("node_modules"))
        root.refresh(false, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        val tool = tool("taiga_ui_inspect_app")
        val features = (0..4).map { "app/feature-$it" }
        val requests = features.map { request(it) }
        benchmarkValidation(
            scenario = "angular-1000",
            release = requireNotNull(System.getenv("VALIDATION_TAIGA")),
            files = 2000,
            findings = 40,
            measure = { requests.map { tool.callInProject(it) } },
        ) { results ->
            results.forEachIndexed { index, result ->
                val report = result.successData()
                val feature = features[index]
                assertEquals(feature, report.getValue("application").jsonPrimitive.content)
                assertEquals("false", report.getValue("partial").jsonPrimitive.content)
                assertEquals("400", report.getValue("inspectedFiles").jsonPrimitive.content)
                val findings = report.getValue("findings").jsonArray.map { it.jsonObject }
                val expected = (0..7).map { "$feature/view-${index * 200 + it * 25}.html" }
                assertEquals(expected.sorted(), findings.map { it.getValue("file").jsonPrimitive.content }.sorted())
                val rules = findings.map { it.getValue("inspection").jsonPrimitive.content }.toSet()
                assertEquals(setOf("DuplicateTaigaUIEventModifier"), rules)
            }
        }
        // Keep the truncation control outside the timed samples.
        val partial = tool.callInProject(request("app")).successData()
        assertEquals("true", partial.getValue("partial").jsonPrimitive.content)
        assertEquals("500", partial.getValue("inspectedFiles").jsonPrimitive.content)
    }

    private fun request(source: String): JsonObject =
        buildJsonObject {
            put("source", source)
            put("limit", 50)
        }
}
