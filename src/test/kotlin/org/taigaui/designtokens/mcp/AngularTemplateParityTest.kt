package org.taigaui.designtokens.mcp

import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.cli.runCli
import org.taigaui.designtokens.core.scanAngularTemplates
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files

class AngularTemplateParityTest : TaigaMcpTestCase() {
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
            export declare class TuiTreeComponent {
                static ɵcmp: i0.ɵɵComponentDeclaration<TuiTreeComponent, "tui-tree", never,
                    {"value":{"alias":"value";"required":true}}>;
            }
            """.trimIndent(),
        )
        val text =
            """
            import {Component} from '@angular/core';
            import {TuiTreeComponent} from '@taiga-ui/kit';
            @Component({imports: [TuiTreeComponent], template: '@if (show) {<tui-tree/>}'})
            class Example {}
            """.trimIndent()
        Files.writeString(app.resolve("example.ts"), text)
        root.refresh(false, true)

        val expected = scanAngularTemplates(app, 20)
        val finding =
            expected
                .getValue("findings")
                .jsonArray
                .single()
                .jsonObject
        assertEquals(text.indexOf("<tui-tree/>").toString(), finding["start"].toString())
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
