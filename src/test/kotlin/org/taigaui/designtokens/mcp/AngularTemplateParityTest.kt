package org.taigaui.designtokens.mcp

import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.cli.runCli
import org.taigaui.designtokens.completion.proposedTemplate
import org.taigaui.designtokens.core.awaitAngularWorker
import org.taigaui.designtokens.core.scanAngularTemplates
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat

class AngularTemplateParityTest : TaigaMcpTestCase() {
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
            assertFalse(report.toString().contains(root.toString()))
        }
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
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiComboBox, "input[tuiComboBox]", never, {}>;
            }
            export declare class TuiMultiSelect {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiMultiSelect, "select[tuiMultiSelect]", never, {}>;
            }
            export declare class TuiInputChipDirective {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiInputChipDirective, "input[tuiInputChip]", never, {}>;
            }
            export declare class TuiTreeComponent {
                static ɵcmp: i0.ɵɵComponentDeclaration<TuiTreeComponent, "tui-tree", never,
                    {"value":{"alias":"value";"required":true}}>;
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
                static ɵcmp: x.ɵɵComponentDeclaration<TuiTextfieldComponent, "tui-textfield:not([multi])", never, {}>;
            }
            export declare class TuiTextfieldMultiComponent {
                static ɵcmp: x.ɵɵComponentDeclaration<TuiTextfieldMultiComponent, "tui-textfield[multi]", never, {}>;
            }
            export declare const TuiTextfield: readonly [
                typeof TuiTextfieldComponent, typeof TuiTextfieldMultiComponent
            ];
            export declare class TuiInput {
                static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput, "input[tuiInput]", never, {}>;
            }
            """.trimIndent(),
        )
        val text =
            """
            import {Component} from '@angular/core';
            import {TuiInput, TuiTextfield} from '@taiga-ui/core';
            import {TuiComboBox, TuiMultiSelect, TuiTreeComponent, TuiInputChipDirective} from '@taiga-ui/kit';
            @Component({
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

        val output = ByteArrayOutputStream()
        val args = listOf("--offline", "--project", app.toString(), "templates", "--json")
        assertEquals(1, runCli(args, PrintStream(output), System.err))
        assertEquals(expected, Json.parseToJsonElement(output.toString()))
        val request =
            buildJsonObject {
                put("source", "app")
                put("mode", "templates")
            }
        assertEquals(expected, tool("taiga_ui_inspect_app").callInProject(request).successData())
        assertEquals(text, Files.readString(app.resolve("example.ts")))
    }
}
