package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.ClientInfo
import com.intellij.mcpserver.McpCallAdditionalDataElement
import com.intellij.mcpserver.McpCallInfo
import com.intellij.mcpserver.McpTool
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolsProvider
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider
import com.intellij.openapi.project.Project
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.Future

abstract class TaigaMcpTestCase : HeavyPlatformTestCase() {
    protected fun writeApp(
        path: Path,
        version: String,
        icon: String,
    ) {
        val scoped = path.resolve("node_modules/@taiga-ui")
        val core = Files.createDirectories(scoped.resolve("core"))
        val icons = Files.createDirectories(scoped.resolve("icons/src"))
        Files.writeString(core.resolve("package.json"), """{"name":"@taiga-ui/core","version":"$version"}""")
        Files.writeString(icons.parent.resolve("package.json"), """{"name":"@taiga-ui/icons","version":"$version"}""")
        Files.writeString(icons.resolve("$icon.svg"), """<svg xmlns="http://www.w3.org/2000/svg"/>""")
    }

    protected fun assertUndoRedo(
        document: Document,
        before: String,
        after: String,
    ) {
        assertEquals(after, document.text)
        val factory = EditorFactory.getInstance()
        val editor = factory.createEditor(document, project)

        try {
            val textEditor = TextEditorProvider.getInstance().getTextEditor(editor)
            val undoManager = UndoManager.getInstance(project)
            assertTrue("Expected an undoable IDE command", undoManager.isUndoAvailable(textEditor))
            undoManager.undo(textEditor)
            assertEquals(before, document.text)
            assertTrue("Expected a redoable IDE command", undoManager.isRedoAvailable(textEditor))
            undoManager.redo(textEditor)
            assertEquals(after, document.text)
        } finally {
            factory.releaseEditor(editor)
        }
    }

    protected fun McpToolCallResult.successData(): JsonObject {
        assertFalse(toString(), isError)

        return requireNotNull(structuredContent)
    }

    protected fun tool(name: String): McpTool = registeredMcpTools().single { it.descriptor.name == name }

    protected fun McpTool.submitInProject(
        args: JsonObject,
        target: Project,
    ): Future<McpToolCallResult> {
        val info =
            McpCallInfo(
                callId = 1,
                clientInfo = ClientInfo("test", "1"),
                project = target,
                mcpToolDescriptor = descriptor,
                rawArguments = args,
                meta = buildJsonObject {},
                mcpSessionOptions = McpServerService.McpSessionOptions(McpServerService.AskCommandExecutionMode.ASK),
                headers = emptyMap(),
            )

        return AppExecutorUtil.getAppExecutorService().submit(
            Callable { runBlocking(McpCallAdditionalDataElement(info)) { call(args) } },
        )
    }

    protected fun McpTool.callInProject(
        args: JsonObject,
        target: Project = project,
    ): McpToolCallResult {
        val start = System.nanoTime()
        val response = PlatformTestUtil.waitForFuture(submitInProject(args, target))
        val elapsed = System.nanoTime() - start
        val name = descriptor.name
        if (!response.isError && name in taigaMcpEffects) {
            val size = requireNotNull(response.structuredContent).toString().toByteArray().size
            val budget = fixtureBudgets.getValue(name)
            assertTrue("$name returned $size structured bytes, budget $budget", size <= budget)
            val reports = Files.createDirectories(Path.of("build/reports/mcp-fixtures"))
            Files.writeString(Files.createTempFile(reports, "sample-", ".tsv"), "$name\t$size\t$elapsed\n")
        }
        return response
    }
}

internal fun registeredMcpTools(): List<McpTool> = McpToolsProvider.EP.extensionList.flatMap { it.getTools() }

internal val fixtureBudgets: Map<String, Int> by lazy {
    val registry = Json.parseToJsonElement(Files.readString(Path.of("docs/mcp-audit.json"))).jsonObject
    registry.mapValues { (_, row) ->
        row.jsonObject
            .getValue("responseBudgetBytes")
            .jsonPrimitive.int
    }
}
