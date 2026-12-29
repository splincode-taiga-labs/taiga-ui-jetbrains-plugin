package org.taigaui.designtokens.mcp

import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef
import com.intellij.openapi.util.SystemInfo
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.taigaui.designtokens.cli.runCli
import org.taigaui.designtokens.completion.proposedTemplate
import org.taigaui.designtokens.completion.templateReviewSummary
import org.taigaui.designtokens.core.awaitAngularWorker
import org.taigaui.designtokens.core.scanAngularTemplates
import org.taigaui.designtokens.nodeOnPath
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Callable

class AngularTemplateParityTest : TaigaMcpTestCase() {
    fun testTemplateReviewSeparatesInstalledHelpersFromRuntimeEvidence() {
        fun summary(helpers: String): String {
            val report =
                Json.parseToJsonElement(
                    """{"status":"clean","findings":[],"skipped":[],"integrations":$helpers}""",
                )
            return templateReviewSummary(report.jsonObject)
        }

        val none = summary("""{"webmcp":null,"playwright":null}""")
        assertTrue(none.contains("No supported browser helpers detected"))
        val web = summary("""{"webmcp":"0.1.1","playwright":null}""")
        assertTrue(web.contains("Detected WebMCP 0.1.1. Browser checks were not run."))
        assertFalse(web.contains("Playwright"))
        val both = summary("""{"webmcp":"0.1.1","playwright":"1.2.0"}""")
        assertTrue(both.contains("Detected WebMCP 0.1.1, Playwright 1.2.0. Browser checks were not run."))
    }

    fun testProjectNodeTakesPriorityOnlyWhileExecutable() {
        val root = getOrCreateProjectBaseDir()
        assumeTrue(Files.getFileStore(root.toNioPath()).supportsFileAttributeView("posix"))
        PsiTestUtil.addContentRoot(module, root)
        val directory = Files.createDirectories(root.toNioPath().resolve(".nvm/versions/node/v24.15.0/bin"))
        val node = Files.writeString(directory.resolve("node"), "#!/bin/sh\nexit 1\n").toFile()
        val request =
            buildJsonObject {
                put("source", ".")
                put("mode", "templates")
            }
        val inspect = tool("taiga_ui_inspect_app")
        val manager = NodeJsInterpreterManager.getInstance(project)

        fun skipReason(): String {
            val report = inspect.callInProject(request).successData()
            val skipped = report.getValue("skipped").jsonArray
            val gap = skipped.single().jsonObject
            return gap.getValue("reason").jsonPrimitive.content
        }

        assertTrue(node.setExecutable(true))
        manager.setInterpreterRef(NodeJsInterpreterRef.create(node.absolutePath), testRootDisposable)
        assertEquals("node_unavailable", skipReason())

        assertTrue(node.setExecutable(false))
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertEquals("no_supported_templates", skipReason())
        }
    }

    fun testNodePathLookupStopsAtFirstExecutableWithinTheSearchLimit() {
        val root = getOrCreateProjectBaseDir().toNioPath()

        fun installNode(directory: Path): File {
            val name = if (SystemInfo.isWindows) "node.exe" else "node"
            val file = Files.createFile(directory.resolve(name)).toFile()
            if (!SystemInfo.isWindows) assertTrue(file.setExecutable(true))
            return file
        }

        val first = installNode(Files.createDirectory(root.resolve("first bin")))
        val second = installNode(Files.createDirectory(root.resolve("second")))
        val missing = root.resolve("missing").toString() + File.pathSeparator
        assertNull(nodeOnPath(null))
        assertEquals(first, nodeOnPath(first.parent + File.pathSeparator + second.parent))
        assertEquals(second, nodeOnPath(missing.repeat(127) + second.parent))
        assertNull(nodeOnPath(missing.repeat(128) + second.parent))
    }

    fun testNodeLauncherOutputIsNotExposedAsAReport() {
        val root = getOrCreateProjectBaseDir().toNioPath()
        assumeTrue(Files.getFileStore(root).supportsFileAttributeView("posix"))
        val node = root.resolve("node")
        val invalid = """{"schemaVersion":1,"status":"clean","analyzed":1,"partial":null,"findings":[],"skipped":[]}"""
        val empty = """{"schemaVersion":1,"status":"clean","analyzed":0,"partial":false,"findings":[],"skipped":[]}"""
        for (output in listOf("", "not a report", "{}", "\\0377", invalid, empty)) {
            Files.writeString(node, "#!/bin/sh\nprintf '%b' '$output'\n")
            assertTrue(node.toFile().setExecutable(true))
            val report = scanAngularTemplates(root, 1, node.toString())
            assertEquals(output, "incomplete", report.getValue("status").jsonPrimitive.content)
            assertEquals(output, "true", report.getValue("partial").jsonPrimitive.content)
        }
    }

    fun testCancellationReapsWorkerBeforeReturningToCaller() {
        val process = ProcessBuilder("node", "-e", "setInterval(() => {}, 1000)").start()
        val cancelled = java.util.concurrent.CancellationException("cancel scan")
        try {
            val failure =
                runCatching {
                    awaitAngularWorker(process) {
                        assertTrue(process.isAlive)
                        throw cancelled
                    }
                }.exceptionOrNull()
            assertSame(cancelled, failure)
            assertFalse(process.isAlive)
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    fun testEelWorkerUsesTheSameReportAsTheLocalWorker() {
        val root = getOrCreateProjectBaseDir().toNioPath()
        Files.writeString(root.resolve("package.json"), "{}")
        val node = requireNotNull(nodeOnPath(System.getenv("PATH"))).absolutePath
        val expected = scanAngularTemplates(root, 1, node)
        val task =
            AppExecutorUtil.getAppExecutorService().submit(
                Callable {
                    runBlocking {
                        scanAngularTemplatesWithEel(root, 1, LocalEelDescriptor, node) {}
                    }
                },
            )

        assertEquals(expected, PlatformTestUtil.waitForFuture(task))
        val gap =
            expected
                .getValue("skipped")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("no_supported_templates", gap.getValue("reason").jsonPrimitive.content)
        assertEquals("{}", Files.readString(root.resolve("package.json")))
    }

    fun testMissingInterpreterReportsConfigurationError() {
        val root = getOrCreateProjectBaseDir().toNioPath()
        for (node in listOf(null, root.resolve("missing-node").toString())) {
            val report = scanAngularTemplates(root, 1, node)
            assertEquals("incomplete", report.getValue("status").jsonPrimitive.content)
            assertEquals("true", report.getValue("partial").jsonPrimitive.content)
            assertTrue(report.getValue("findings").jsonArray.isEmpty())
            val skipped = report.getValue("skipped").jsonArray
            val gap = skipped.single().jsonObject
            assertEquals("node_unavailable", gap.getValue("reason").jsonPrimitive.content)
            val message = gap.getValue("message").jsonPrimitive.content
            assertTrue(message.contains("JavaScript Runtime"))
            assertTrue(message.contains("PATH"))
            assertFalse(report.toString().contains(root.toString()))
        }
    }

    fun testFailedWorkerReportsIncompleteInsteadOfThrowing() {
        val root = getOrCreateProjectBaseDir().toNioPath()
        val bin = File(System.getProperty("java.home"), "bin")
        val executable = listOf(File(bin, "java"), File(bin, "java.exe")).first(File::isFile)

        val report = scanAngularTemplates(root, 1, executable.absolutePath)

        assertEquals("incomplete", report.getValue("status").jsonPrimitive.content)
        assertEquals("true", report.getValue("partial").jsonPrimitive.content)
        assertTrue(report.getValue("findings").jsonArray.isEmpty())
        val gap =
            report
                .getValue("skipped")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("node_unavailable", gap.getValue("reason").jsonPrimitive.content)
        assertFalse(report.toString().contains(root.toString()))
    }

    fun testInvalidWorkspaceManifestReportsPackageMetadataError() {
        val root = getOrCreateProjectBaseDir().toNioPath()
        val manifest = root.resolve("package.json")
        Files.writeString(manifest, """{"workspaces":""")

        val report = scanAngularTemplates(root, 1)
        val gap =
            report
                .getValue("skipped")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("incomplete", report.getValue("status").jsonPrimitive.content)
        assertEquals("unavailable_workspace", gap.getValue("reason").jsonPrimitive.content)
        assertTrue(report.getValue("findings").jsonArray.isEmpty())
        val summary = templateReviewSummary(report)
        assertTrue(summary.contains("package.json"))
        assertFalse(summary.contains("JavaScript Runtime"))
        assertFalse(report.toString().contains(root.toString()))

        Files.writeString(manifest, "{}")
        val repaired = scanAngularTemplates(root, 1)
        val repairedGap =
            repaired
                .getValue("skipped")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("no_supported_templates", repairedGap.getValue("reason").jsonPrimitive.content)
    }

    fun testIdenticalTemplateRangesAcrossConsumers() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val app = root.toNioPath().resolve("app")
        writeApp(app, "5.36.0", "eye")
        val kit = Files.createDirectories(app.resolve("node_modules/@taiga-ui/kit"))
        Files.writeString(
            kit.resolve("package.json"),
            """{"name":"@taiga-ui/kit","version":"5.36.0","exports":{".":{"types":"./index.d.ts"}}}""",
        )
        Files.writeString(
            kit.resolve("index.d.ts"),
            """
            export declare class TuiComboBox {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiComboBox, "input[tuiComboBox]", never, {}, {}, never, never, true>;
            }
            export declare class TuiMultiSelect {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiMultiSelect, "select[tuiMultiSelect]", never, {}, {}, never, never, true>;
            }
            export declare class TuiInputChipDirective {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiInputChipDirective, "input[tuiInputChip]", never, {}, {}, never, never, true>;
            }
            export declare class TuiTreeComponent {
                static ɵcmp: i0.ɵɵComponentDeclaration<TuiTreeComponent, "tui-tree", never,
                    {"value":{"alias":"value";"required":true}}, {}, never, never, true>;
            }
            """.trimIndent(),
        )
        val core = app.resolve("node_modules/@taiga-ui/core")
        Files.writeString(
            core.resolve("package.json"),
            """{"name":"@taiga-ui/core","version":"5.36.0","exports":{".":{"types":"./index.d.ts"}}}""",
        )
        Files.writeString(
            core.resolve("index.d.ts"),
            """
            export declare class TuiTextfieldComponent {
                static ɵcmp: x.ɵɵComponentDeclaration<TuiTextfieldComponent, "tui-textfield:not([multi])", never, {}, {}, never, never, true>;
            }
            export declare class TuiTextfieldMultiComponent {
                static ɵcmp: x.ɵɵComponentDeclaration<TuiTextfieldMultiComponent, "tui-textfield[multi]", never, {}, {}, never, never, true>;
            }
            export declare const TuiTextfield: readonly [
                typeof TuiTextfieldComponent, typeof TuiTextfieldMultiComponent
            ];
            export declare class TuiInput {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput, "input[tuiInput]", never, {}, {}, never, never, true>;
            }
            """.trimIndent(),
        )
        val text =
            """
            import {Component} from '@angular/core';
            import {TuiInput, TuiTextfield} from '@taiga-ui/core';
            import {TuiComboBox, TuiMultiSelect, TuiTreeComponent, TuiInputChipDirective} from '@taiga-ui/kit';
            @Component({
                standalone: true,
                imports: [TuiTreeComponent, TuiInput, TuiComboBox, TuiMultiSelect, TuiTextfield, TuiInputChipDirective],
                template: `@if (show) {<tui-tree/>}
                    <section><input tuiInput/><input tuiComboBox/><select tuiMultiSelect></select></section>
                    <tui-textfield><input tuiInputChip/></tui-textfield>`
            })
            class Example {}
            """.trimIndent()
        Files.writeString(app.resolve("example.ts"), text)
        root.refresh(false, true)

        val expected = scanAngularTemplates(app, 20)
        val ranges =
            mapOf(
                "TaigaTreeRequiredInput" to "<tui-tree/>",
                "TaigaInputTextfield" to "tuiInput",
                "TaigaComboBoxTextfield" to "tuiComboBox",
                "TaigaMultiSelectTextfield" to "tuiMultiSelect",
                "TaigaMultiSelectMulti" to "tuiInputChip",
            )
        val findings = expected.getValue("findings").jsonArray.map { it.jsonObject }
        assertEquals(ranges.size, findings.size)
        for ((id, token) in ranges) {
            val finding = findings.single { it.getValue("id").jsonPrimitive.content == id }
            val start = text.indexOf(token)
            assertEquals(start.toString(), finding["start"].toString())
            assertEquals((start + token.length).toString(), finding["end"].toString())
        }
        val edits = findings.filter { "edit" in it }
        assertEquals(1, edits.size)
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
        assertEquals(text.replace("<tui-textfield>", "<tui-textfield multi>"), proposedTemplate(text, hash, edits))

        val args = listOf("--offline", "--project", app.toString(), "templates", "--json")
        val request =
            buildJsonObject {
                put("source", "app")
                put("mode", "templates")
            }

        fun assertParity(
            report: JsonObject,
            exit: Int,
        ) {
            val output = ByteArrayOutputStream()
            assertEquals(exit, runCli(args, PrintStream(output), System.err))
            assertEquals(report, Json.parseToJsonElement(output.toString()))
            assertEquals(report, tool("taiga_ui_inspect_app").callInProject(request).successData())
        }

        assertParity(expected, 1)
        val native = templateReviewSummary(expected)
        for (finding in findings) {
            assertTrue(native.contains("${finding["start"]}..${finding["end"]}"))
        }
        assertTrue(native.contains("Strict compilation"))
        assertEquals(text, Files.readString(app.resolve("example.ts")))

        val variant = app.resolve("variant.ts")
        val namespace =
            """
            import {Component} from '@angular/core';
            import * as core from '@taiga-ui/core';
            @Component({standalone: true, imports: [core.TuiInput], template: '<div></div>'})
            class Variant {}
            """.trimIndent()
        Files.writeString(variant, namespace)
        root.refresh(false, true)
        assertEquals(expected.getValue("findings"), scanAngularTemplates(app, 20).getValue("findings"))
        val unsupported =
            listOf(
                namespace.replace("core.TuiInput", "core[key]") to "dynamic_scope",
                namespace.replace("core.TuiInput", "local.TuiInput") to "dynamic_scope",
                namespace.replace("core.TuiInput", "core.TuiUnknown") to "missing_exports",
                namespace.replace("standalone: true", "standalone: false") to "unverified_component_standalone",
            )
        for ((source, reason) in unsupported) {
            Files.writeString(variant, source)
            root.refresh(false, true)
            val partial = scanAngularTemplates(app, 20)
            assertEquals("incomplete", partial.getValue("status").jsonPrimitive.content)
            val gaps = partial.getValue("skipped").jsonArray.map { it.jsonObject }
            val gap = gaps.single()
            assertEquals(reason, gap.getValue("reason").jsonPrimitive.content)
            val retained = partial.getValue("findings").jsonArray.map { it.jsonObject }
            assertEquals(findings.map { it - "edit" }, retained.map { it.toMap() })
            assertTrue(retained.none { "edit" in it })
            assertParity(partial, 4)
            val summary = templateReviewSummary(partial)
            assertTrue(summary.contains("Incomplete template review."))
            assertTrue(summary.contains("variant.ts"))
            assertTrue(summary.contains(reason))
            if (reason == "missing_exports") {
                assertTrue(summary.contains("${gap["start"]}..${gap["end"]}"))
                assertTrue(summary.contains("@taiga-ui/core TuiUnknown unconfirmed"))
            }
            assertEquals(text, Files.readString(app.resolve("example.ts")))
        }

        Files.delete(variant)
        Files.writeString(app.resolve("example.ts"), namespace)
        root.refresh(false, true)
        val clean = scanAngularTemplates(app, 20)
        assertParity(clean, 0)
        val nativeClean = templateReviewSummary(clean)
        assertTrue(nativeClean.contains("No findings in supported templates."))
        assertTrue(nativeClean.contains("Strict compilation"))
        assertTrue(nativeClean.contains("accessibility, icons and runtime"))
    }
}
