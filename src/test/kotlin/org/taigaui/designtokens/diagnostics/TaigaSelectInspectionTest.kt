package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.taigaui.designtokens.documentation.TaigaDocumentationAngularFixture

class TaigaSelectInspectionTest : BasePlatformTestCase() {
    fun testInstalledSelectAndDependencyChange() {
        configure()
        assertEquals(1, findings(BROKEN))
        assertEquals(0, findings(BROKEN.replace("[items]", "new [items]")))
        assertEquals(0, findings(BROKEN.replace("[items]", "[attr.new]=\"flag\" [items]")))
        assertEquals(0, findings(BROKEN.replace("tuiSelect", "tuiInput")))
        assertEquals(0, findings(BROKEN.replace("tui-textfield", "tui-select")))
        assertEquals(1, findings(BROKEN))
        val kit = myFixture.findFileInTempDir("node_modules/@taiga-ui/kit/package.json")
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(kit, manifest("@taiga-ui/kit", "5.18.0"))
        }
        assertEquals(0, findings(BROKEN))
    }

    fun testUnimportedSelect() {
        configure(includeSelect = false)
        assertEquals(0, findings(BROKEN))
    }

    fun testUnimportedDropdown() {
        configure(includeDropdown = false)
        assertEquals(0, findings(BROKEN))
    }

    private fun findings(template: String): Int {
        val document = myFixture.editor.document
        WriteCommandAction.runWriteCommandAction(project) { document.setText(template) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val highlights = myFixture.doHighlighting()
        assertEquals(template, document.text)
        return highlights.count { it.description?.startsWith("Taiga UI 4.69.0 Select") == true }
    }

    private fun configure(
        includeSelect: Boolean = true,
        includeDropdown: Boolean = true,
    ) {
        val files = myFixture.tempDirFixture
        files.createFile("angular.json", """{"projects":{"test":{"projectType":"application","root":""}}}""")
        files.createFile(
            "package.json",
            """{"dependencies":{"@angular/core":"17.3.0","@taiga-ui/core":"4.69.0","@taiga-ui/kit":"4.69.0"}}""",
        )
        files.createFile("node_modules/@angular/core/package.json", manifest("@angular/core", "17.3.0"))
        files.createFile("node_modules/@angular/core/index.d.ts", TaigaDocumentationAngularFixture.CORE_DECLARATIONS)
        for (pkg in listOf("@taiga-ui/core", "@taiga-ui/kit")) {
            files.createFile("node_modules/$pkg/package.json", manifest(pkg, "4.69.0"))
        }
        files.createFile(
            "node_modules/@taiga-ui/core/index.d.ts",
            declarations(
                "TuiTextfieldComponent" to "tui-textfield:not([multi])",
                "TuiTextfieldDropdownDirective" to "ng-template[tuiTextfieldDropdown]",
            ),
        )
        files.createFile(
            "node_modules/@taiga-ui/kit/index.d.ts",
            declarations(
                "TuiSelectDirective" to "input[tuiSelect]",
                "TuiDataListWrapperComponent" to
                    "tui-data-list-wrapper:not([labels]), tui-data-list-wrapper:not([labels])[new]",
            ),
        )
        val dropdown = if (includeDropdown) ", TuiTextfieldDropdownDirective" else ""
        val select = if (includeSelect) ", TuiSelectDirective" else ""
        files.createFile(
            "src/component.ts",
            """
            import {Component} from '@angular/core';
            import {TuiTextfieldComponent, TuiTextfieldDropdownDirective} from '@taiga-ui/core';
            import {TuiSelectDirective, TuiDataListWrapperComponent} from '@taiga-ui/kit';
            @Component({selector: 'example', templateUrl: './component.html', standalone: true,
                imports: [TuiTextfieldComponent$dropdown, TuiDataListWrapperComponent$select]})
            export class App { items = ['Ada']; flag = true; }
            """.trimIndent(),
        )
        myFixture.enableInspections(TaigaSelectInspection())
        myFixture.configureFromExistingVirtualFile(files.createFile("src/component.html", BROKEN))
    }

    private fun manifest(
        name: String,
        version: String,
    ) = """{"name":"$name","version":"$version","types":"index.d.ts"}"""

    private fun declarations(vararg entries: Pair<String, String>): String =
        entries.joinToString("\n", prefix = "import * as i0 from '@angular/core';\n") { (name, selector) ->
            """export declare class $name {
                static ɵdir: i0.ɵɵDirectiveDeclaration<$name, "$selector", never, {}, {}, never, never, true>;
            }"""
        }

    private companion object {
        const val BROKEN =
            """<tui-textfield tuiChevron><input tuiSelect />
            <tui-data-list-wrapper *tuiTextfieldDropdown [items]="items" /></tui-textfield>"""
    }
}
