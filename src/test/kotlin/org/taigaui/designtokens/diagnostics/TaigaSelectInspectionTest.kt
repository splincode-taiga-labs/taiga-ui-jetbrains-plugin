package org.taigaui.designtokens.diagnostics

import com.intellij.codeInspection.InspectionEngine
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.PairProcessor
import org.junit.Assert.assertThrows
import org.taigaui.designtokens.documentation.TaigaDocumentationAngularFixture

class TaigaSelectInspectionTest : BasePlatformTestCase() {
    fun testBenchmarkSelectHighlighting() {
        val version = "4.93.0"
        configure(version = version)
        val document = myFixture.editor.document
        val template = OPTIONS.replace("tuiSelect", "tuiSelect aria-label='Person'").repeat(8)
        benchmarkValidation(
            scenario = "editor",
            release = version,
            files = 1,
            findings = 8,
            prepare = { index ->
                val text = template.replace("Ada", if (index % 2 == 0) "Eva" else "Mia")
                WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
                PsiDocumentManager.getInstance(project).commitAllDocuments()
            },
            measure = { myFixture.doHighlighting() },
        ) { highlights ->
            val prefix = "Taiga UI $version Select cannot select this option"
            assertEquals(8, highlights.count { it.description?.startsWith(prefix) == true })
        }
    }

    fun testInstalledSelectAndDependencyChange() {
        if (java.lang.Boolean.getBoolean("taiga.test.withoutMcp")) {
            assertFalse(PluginManagerCore.isLoaded(PluginId.getId("com.intellij.mcpServer")))
        }
        configure()
        assertEquals(1, findings(BROKEN))
        assertEquals(0, findings(BROKEN.replace("[items]", "new [items]")))
        for (expression in listOf("true", "false", "flag ? true : null")) {
            assertEquals(1, findings(BROKEN.replace("[items]", "[attr.new]=\"$expression\" [items]")))
        }
        assertEquals(0, findings(BROKEN.replace("[items]", "new [attr.new]=\"flag\" [items]")))
        assertEquals(0, findings(BROKEN.replace("[items]", "[attr.new]=\"flag\" custom [items]")))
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

    fun testSharedTemplateDoesNotInheritEitherConsumersOptionContract() {
        val files = myFixture.tempDirFixture
        files.createFile("package.json", """{"private":true}""")
        files.createFile("libs/shared/project.json", """{"projectType":"library"}""")
        val shared = files.createFile("libs/shared/options.html", OPTIONS)
        install("apps/legacy/", "4.93.0")
        install("apps/modern/", "5.18.0")
        val legacy = files.createFile("apps/legacy/src/views/component.html", OPTIONS)
        val modern =
            files.createFile(
                "apps/modern/src/views/component.html",
                OPTIONS.replace("tuiTextfieldDropdown", "tuiDropdown").replace(" new", ""),
            )
        enableSelectInspections()
        checkOptions(legacy, "4.93.0")
        checkOptions(shared, null)
        checkOptions(modern, "5.18.0")
        checkOptions(shared, null)
        val kit = myFixture.findFileInTempDir("apps/legacy/node_modules/@taiga-ui/kit/package.json")
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(kit, manifest("@taiga-ui/kit", "5.18.0"))
        }
        checkOptions(legacy, null)
        checkOptions(modern, "5.18.0")
    }

    private fun checkOptions(
        file: VirtualFile,
        version: String?,
    ) {
        myFixture.configureFromExistingVirtualFile(file)
        val psi = myFixture.file
        val before = psi.text
        val highlights = myFixture.doHighlighting()
        val editor = highlights.mapNotNull { it.description }.filter { "cannot select this option" in it }
        val tools = taigaDoctorInspections(TaigaDoctorMode.APP).filter { it.shortName == OPTION_INSPECTION }
        assertEquals(1, tools.size)
        val doctor =
            InspectionEngine
                .inspectEx(
                    tools,
                    psi,
                    psi.textRange,
                    psi.textRange,
                    false,
                    false,
                    true,
                    ProgressIndicatorBase(),
                    PairProcessor.alwaysTrue(),
                ).values
                .flatten()
                .map { it.descriptionTemplate }
        assertEquals(file.path, if (version == null) 0 else 1, editor.size)
        if (version != null) assertTrue(editor.single().startsWith("Taiga UI $version Select"))
        assertEquals(file.path, editor, doctor)
        assertEquals(before, psi.text)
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
        install("", version, includeSelect, includeDropdown, includeValue, includeButton, includeHost)
        enableSelectInspections()
        val file = myFixture.tempDirFixture.createFile("src/component.html", BROKEN)
        myFixture.configureFromExistingVirtualFile(file)
    }

    private fun enableSelectInspections() {
        myFixture.enableInspections(
            TaigaSelectInspection(),
            TaigaSelectOptionValueInspection(),
            TaigaIconButtonNameInspection(),
            TaigaSelectNameInspection(),
        )
    }

    private fun install(
        base: String,
        version: String,
        includeSelect: Boolean = true,
        includeDropdown: Boolean = true,
        includeValue: Boolean = true,
        includeButton: Boolean = true,
        includeHost: Boolean = false,
    ) {
        val v5 = version.startsWith("5.")
        val option = if (v5) "TuiOption" else "TuiOptionNew"
        val dropdownName = if (v5) "TuiDropdownContent" else "TuiTextfieldDropdownDirective"
        val dropdownAttr = if (v5) "tuiDropdown" else "tuiTextfieldDropdown"
        val marker = if (v5) "" else "[new]"
        val files = myFixture.tempDirFixture
        val plain = "tui-data-list-wrapper:not([labels])"
        val wrapper = if (v5) plain else "$plain, $plain[new]"
        files.createFile("${base}angular.json", """{"projects":{"test":{"projectType":"application","root":""}}}""")
        files.createFile(
            "${base}package.json",
            """{"dependencies":{"@angular/core":"17.3.0","@taiga-ui/core":"$version","@taiga-ui/kit":"$version"}}""",
        )
        files.createFile("${base}node_modules/@angular/core/package.json", manifest("@angular/core", "17.3.0"))
        files.createFile(
            "${base}node_modules/@angular/core/index.d.ts",
            TaigaDocumentationAngularFixture.CORE_DECLARATIONS,
        )
        for (pkg in listOf("@taiga-ui/core", "@taiga-ui/kit")) {
            files.createFile("${base}node_modules/$pkg/package.json", manifest(pkg, version))
        }
        files.createFile(
            "${base}node_modules/@taiga-ui/core/components/textfield/textfield.d.ts",
            "export declare const TuiTextfield: readonly [typeof TuiTextfieldComponent, typeof $dropdownName];",
        )
        files.createFile(
            "${base}node_modules/@taiga-ui/kit/components/data-list-wrapper/data-list-wrapper.component.d.ts",
            """static ɵcmp: i0.ɵɵComponentDeclaration<TuiDataListWrapperComponent<any>, "$wrapper", never, """ +
                """{"items": {"alias": "items"}}>;""",
        )
        files.createFile(
            "${base}node_modules/@taiga-ui/core/index.d.ts",
            declarations(
                "TuiButton" to "button[tuiIconButton]",
                "TuiTextfieldComponent" to "tui-textfield:not([multi])",
                dropdownName to "ng-template[$dropdownAttr]",
                "TuiDataListComponent" to "tui-data-list",
                option to "button[tuiOption]$marker",
            ) + valueDeclaration(marker, !v5),
        )
        files.createFile(
            "${base}node_modules/@taiga-ui/kit/index.d.ts",
            declarations(
                "TuiSelectDirective" to "input[tuiSelect]",
                "TuiDataListWrapperComponent" to wrapper,
            ),
        )
        files.createFile("${base}src/name.d.ts", declarations("AppName" to "button[tuiIconButton], input[tuiSelect]"))
        val host = if (includeHost) ", AppName" else ""
        val button = if (includeButton) ", TuiButton" else ""
        val dropdown = if (includeDropdown) ", $dropdownName" else ""
        val value = if (includeValue) ", TuiOptionWithValue" else ""
        val select = if (includeSelect) ", TuiSelectDirective" else ""
        val component =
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
            """.trimIndent()
        val local = if (base.isEmpty()) component else component.replace("./component.html", "./views/component.html")
        files.createFile("${base}src/component.ts", local)
        if (base.isNotEmpty()) {
            val shared = component.replace("./component.html", "../../../libs/shared/options.html")
            files.createFile("${base}src/consumer.ts", shared.replace("class App", "class Consumer"))
        }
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
        const val OPTION_INSPECTION = "TaigaSelectMissingOptionValue"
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
