package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertThrows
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

    fun testRequiredOptionValueNeedsAnInstalledReceiver() {
        configure()
        assertEquals(1, findings(OPTIONS))
        assertEquals(0, findings(OPTIONS.replace("new>Ada", "new [value]=\"items[0]\">Ada")))
        assertEquals(0, findings(OPTIONS.replace("new>Ada", "new (click)=\"reset()\">Reset")))
        assertEquals(0, findings(OPTIONS.replace("new>Ada", "[new]=\"flag\">Ada")))
        assertEquals(0, findings(OPTIONS.replace(" [value]=\"items[1]\"", "")))
        assertEquals(0, findings(OPTIONS.replace("tuiSelect", "tuiInput")))
        assertEquals(1, findings(OPTIONS))
        val core = myFixture.findFileInTempDir("node_modules/@taiga-ui/core/package.json")
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(core, manifest("@taiga-ui/core", "5.18.0"))
        }
        assertEquals(0, findings(OPTIONS))
    }

    fun testOptionWithoutValueDirectiveInScope() {
        configure(includeValue = false)
        assertEquals(0, findings(OPTIONS))
    }

    fun testUpgradeRequiresAnInstalledDropdownAndTargetEvidence() {
        configure()
        val path = "src/component.html"
        val indicator = ProgressIndicatorBase()
        val impact = UpgradeImpact("4.69.0", "5.36.0", verifiedTarget = true)
        val correct = BROKEN.replace("[items]", "new [items]")
        assertEquals(0, findings(correct))
        val finding = impact.bindings(myFixture.file, path, 1, indicator).single()
        assertTrue(finding.confirmedChange)
        assertEquals(2, finding.line)
        assertTrue(finding.message.contains("*tuiDropdown"))
        val unknown = impact.copy(verifiedTarget = false)
        assertFalse(unknown.bindings(myFixture.file, path, 1, indicator).single().confirmedChange)
        assertEmpty(impact.copy(installed = "4.112.0").bindings(myFixture.file, path, 1, indicator))
        findings(correct.replace("tuiSelect", "tuiInput"))
        assertEmpty(impact.bindings(myFixture.file, path, 1, indicator))
        indicator.cancel()
        assertThrows(ProcessCanceledException::class.java) {
            impact.bindings(myFixture.file, path, 1, indicator)
        }
    }

    fun testDeclarationChangeWithoutVersionChange() {
        configure(version = "4.93.0")
        val prefix = "Taiga UI 4.93.0 Select"
        assertEquals(1, findings(BROKEN, prefix))
        val field = myFixture.findFileInTempDir("node_modules/@taiga-ui/core/components/textfield/textfield.d.ts")
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(field, "export declare const TuiTextfield: readonly [typeof TuiTextfieldComponent];")
        }
        assertEquals(0, findings(BROKEN, prefix))
        assertEquals(0, findings(SELECT_FIELD, SELECT_MESSAGE))
        assertEquals(1, findings(ICON_BUTTON, BUTTON_MESSAGE))
    }

    fun testRecentV4() {
        configure(version = "4.112.0")
        assertEquals(1, findings(BROKEN, "Taiga UI 4.112.0 Select"))
        assertEquals(1, findings(OPTIONS, "Taiga UI 4.112.0 Select"))
        assertEquals(1, findings(ICON_BUTTON, BUTTON_MESSAGE))
        assertEquals(1, findings(SELECT_FIELD, SELECT_MESSAGE))
        val kit = myFixture.findFileInTempDir("node_modules/@taiga-ui/kit/package.json")
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(kit, manifest("@taiga-ui/kit", "4.69.0"))
        }
        assertEquals(0, findings(BROKEN, "Taiga UI"))
        assertEquals(0, findings(SELECT_FIELD, SELECT_MESSAGE))
    }

    fun testV5UsesDropdownWithoutNewAndOptionalValueReceiver() {
        configure(version = "5.36.0")
        val template = OPTIONS.replace("tuiTextfieldDropdown", "tuiDropdown").replace(" new", "")
        val prefix = "Taiga UI 5.36.0 Select"
        assertEquals(1, findings(template, prefix))
        assertEquals(0, findings(template.replace("tuiOption>Ada", "tuiOption [value]='items[0]'>Ada"), prefix))
        assertEquals(0, findings(BROKEN.replace("tuiTextfieldDropdown", "tuiDropdown"), prefix))
        assertEquals(0, findings(OPTIONS, prefix))
        assertEquals(1, findings(ICON_BUTTON, BUTTON_MESSAGE))
        assertEquals(1, findings(SELECT_FIELD, SELECT_MESSAGE))
    }

    fun testUnimportedSelect() {
        configure(includeSelect = false)
        assertEquals(0, findings(BROKEN))
    }

    fun testUnimportedDropdown() {
        configure(includeDropdown = false)
        assertEquals(0, findings(BROKEN))
    }

    fun testIconButtonAccessibleName() {
        configure()
        assertEquals(1, findings(ICON_BUTTON, BUTTON_MESSAGE))
        val named =
            """
            <button tuiIconButton iconStart="@tui.eye">Show</button>
            <button tuiIconButton iconStart="@tui.eye">{{action}}</button>
            <button tuiIconButton iconStart="@tui.eye"><ng-content /></button>
            <button tuiIconButton iconStart="@tui.eye" aria-label="Show"></button>
            <button tuiIconButton iconStart="@tui.eye" [attr.aria-label]="action"></button>
            <button tuiIconButton iconStart="@tui.eye" title="Show"></button>
            <button tuiIconButton iconStart="@tui.eye" appName></button>
            <button tuiIconButton [iconStart]="icon"></button>
            <label>Show $ICON_BUTTON</label>
            """.trimIndent()
        for (template in named.lines()) {
            assertEquals(template, 0, findings(template, BUTTON_MESSAGE))
        }
    }

    fun testSelectAccessibleName() {
        configure()
        assertEquals(1, findings(SELECT_FIELD, SELECT_MESSAGE))
        val named =
            """
            <tui-textfield><label tuiLabel>Person</label><input tuiSelect /></tui-textfield>
            <label for="person">Person</label><tui-textfield><input tuiSelect id="person" /></tui-textfield>
            <span id="name">Name</span><tui-textfield><input tuiSelect aria-labelledby="name" /></tui-textfield>
            <tui-textfield><input tuiSelect [attr.aria-labelledby]="id" /></tui-textfield>
            <tui-textfield><input tuiSelect placeholder="Person" /></tui-textfield>
            <tui-textfield><input tuiSelect appName /></tui-textfield>
            <label>Person $SELECT_FIELD</label>
            """.trimIndent()
        assertEquals(0, findings(named, SELECT_MESSAGE))
    }

    fun testAccessibleNamesRequireImportedReceivers() {
        configure(includeButton = false, includeSelect = false)
        assertEquals(0, findings(ICON_BUTTON, BUTTON_MESSAGE))
        assertEquals(0, findings(SELECT_FIELD, SELECT_MESSAGE))
    }

    fun testAdditionalDirectiveCanSupplyNameWithoutExtraAttributes() {
        configure(includeHost = true)
        assertEquals(0, findings(ICON_BUTTON, BUTTON_MESSAGE))
        assertEquals(0, findings(SELECT_FIELD, SELECT_MESSAGE))
    }

    private fun findings(
        template: String,
        prefix: String = "Taiga UI 4.69.0 Select",
    ): Int {
        val document = myFixture.editor.document
        WriteCommandAction.runWriteCommandAction(project) { document.setText(template) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val highlights = myFixture.doHighlighting()
        assertEquals(template, document.text)
        return highlights.count { it.description?.startsWith(prefix) == true }
    }

    private fun configure(
        includeSelect: Boolean = true,
        includeDropdown: Boolean = true,
        includeValue: Boolean = true,
        includeButton: Boolean = true,
        includeHost: Boolean = false,
        version: String = "4.69.0",
    ) {
        val v5 = version.startsWith("5.")
        val option = if (v5) "TuiOption" else "TuiOptionNew"
        val dropdownName = if (v5) "TuiDropdownContent" else "TuiTextfieldDropdownDirective"
        val dropdownAttr = if (v5) "tuiDropdown" else "tuiTextfieldDropdown"
        val marker = if (v5) "" else "[new]"
        val files = myFixture.tempDirFixture
        val plain = "tui-data-list-wrapper:not([labels])"
        val wrapper = if (v5) plain else "$plain, $plain[new]"
        files.createFile("angular.json", """{"projects":{"test":{"projectType":"application","root":""}}}""")
        files.createFile(
            "package.json",
            """{"dependencies":{"@angular/core":"17.3.0","@taiga-ui/core":"$version","@taiga-ui/kit":"$version"}}""",
        )
        files.createFile("node_modules/@angular/core/package.json", manifest("@angular/core", "17.3.0"))
        files.createFile("node_modules/@angular/core/index.d.ts", TaigaDocumentationAngularFixture.CORE_DECLARATIONS)
        for (pkg in listOf("@taiga-ui/core", "@taiga-ui/kit")) {
            files.createFile("node_modules/$pkg/package.json", manifest(pkg, version))
        }
        files.createFile(
            "node_modules/@taiga-ui/core/components/textfield/textfield.d.ts",
            "export declare const TuiTextfield: readonly [typeof TuiTextfieldComponent, typeof $dropdownName];",
        )
        files.createFile(
            "node_modules/@taiga-ui/kit/components/data-list-wrapper/data-list-wrapper.component.d.ts",
            """static ɵcmp: i0.ɵɵComponentDeclaration<TuiDataListWrapperComponent<any>, "$wrapper", never, """ +
                """{"items": {"alias": "items"}}>;""",
        )
        files.createFile(
            "node_modules/@taiga-ui/core/index.d.ts",
            declarations(
                "TuiButton" to "button[tuiIconButton]",
                "TuiTextfieldComponent" to "tui-textfield:not([multi])",
                dropdownName to "ng-template[$dropdownAttr]",
                "TuiDataListComponent" to "tui-data-list",
                option to "button[tuiOption]$marker",
            ) + valueDeclaration(marker, !v5),
        )
        files.createFile(
            "node_modules/@taiga-ui/kit/index.d.ts",
            declarations(
                "TuiSelectDirective" to "input[tuiSelect]",
                "TuiDataListWrapperComponent" to wrapper,
            ),
        )
        files.createFile("src/name.d.ts", declarations("AppName" to "button[tuiIconButton], input[tuiSelect]"))
        val host = if (includeHost) ", AppName" else ""
        val button = if (includeButton) ", TuiButton" else ""
        val dropdown = if (includeDropdown) ", $dropdownName" else ""
        val value = if (includeValue) ", TuiOptionWithValue" else ""
        val select = if (includeSelect) ", TuiSelectDirective" else ""
        files.createFile(
            "src/component.ts",
            """
            import {Component} from '@angular/core';
            import {AppName} from './name';
            import {TuiButton, TuiTextfieldComponent, $dropdownName} from '@taiga-ui/core';
            import {TuiDataListComponent, $option, TuiOptionWithValue} from '@taiga-ui/core';
            import {TuiSelectDirective, TuiDataListWrapperComponent} from '@taiga-ui/kit';
            @Component({selector: 'example', templateUrl: './component.html', standalone: true,
                imports: [TuiTextfieldComponent$button$dropdown, TuiDataListWrapperComponent$select,
                    TuiDataListComponent, $option$value$host]})
            export class App { items = ['Ada']; flag = true; }
            """.trimIndent(),
        )
        myFixture.enableInspections(
            TaigaSelectInspection(),
            TaigaSelectOptionValueInspection(),
            TaigaIconButtonNameInspection(),
            TaigaSelectNameInspection(),
        )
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
        const val ICON_BUTTON = """<button tuiIconButton iconStart="@tui.eye"></button>"""
        const val SELECT_FIELD =
            """<tui-textfield tuiChevron><input tuiSelect [formControl]="person" /></tui-textfield>"""
        const val BUTTON_MESSAGE = "Taiga UI icon button has no accessible name"
        const val SELECT_MESSAGE = "Taiga UI Select has no accessible name"
        const val OPTIONS =
            """<tui-textfield tuiChevron><input tuiSelect />
            <tui-data-list *tuiTextfieldDropdown>
                <button tuiOption new>Ada</button>
                <button tuiOption new [value]="items[1]">Lin</button>
            </tui-data-list></tui-textfield>"""
        const val BROKEN =
            """<tui-textfield tuiChevron><input tuiSelect />
            <tui-data-list-wrapper *tuiTextfieldDropdown [items]="items" /></tui-textfield>"""

        fun valueDeclaration(
            marker: String,
            required: Boolean,
        ) = """
            export declare class TuiOptionWithValue {
                valueSetter: string;
                static ɵdir: i0.ɵɵDirectiveDeclaration<TuiOptionWithValue, "button[tuiOption][value]$marker", never,
                    {"valueSetter": {"alias": "value"; "required": $required}}, {}, never, never, true>;
            }
        """
    }
}
