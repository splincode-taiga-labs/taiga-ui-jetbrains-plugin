package org.taigaui.designtokens.completion

import com.intellij.modcommand.ActionContext
import com.intellij.modcommand.ModCommand
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class GenerateTaigaSelectIntentionTest : BasePlatformTestCase() {
    private val action = GenerateTaigaSelectIntention()

    fun testNativeActionAndUndoInMixedWorkspace() {
        install("four", "4.69.0")
        install("five", "5.36.0")
        for ((app, release) in listOf("four" to "4.69.0", "five" to "5.36.0")) {
            open(app)
            val intention = myFixture.findSingleIntention("Generate Taiga UI person Select ($release)")
            assertEquals("", myFixture.editor.document.text)
            myFixture.launchAction(intention)
            val code = myFixture.editor.document.text
            assertTrue(code.contains("export class PersonSelectComponent"))
            assertEquals(app == "four", code.contains("*tuiTextfieldDropdown new"))
            assertEquals(app == "five", code.contains("*tuiDropdown"))
            myFixture.performEditorAction("\$Undo")
            assertEquals("", myFixture.editor.document.text)
        }
    }

    fun testChangedFilePreservesExistingImports() {
        install("app", "4.112.0")
        open("app")
        val context = context()
        assertNotNull(action.getPresentation(context))
        val existing = "import {Component} from '@angular/core';"
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(existing) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertEquals(ModCommand.nop(), action.perform(context))
        assertEquals(existing, myFixture.editor.document.text)
    }

    fun testUnavailableExportAndUnknownVersion() {
        install("partial", "4.69.0", includeSelect = false)
        install("unknown", "5.0.0")
        for (app in listOf("partial", "unknown")) {
            open(app)
            assertNull(action.getPresentation(context()))
        }
    }

    private fun context(): ActionContext = ActionContext.from(myFixture.editor, myFixture.file)

    private fun open(app: String) {
        val file = myFixture.addFileToProject("apps/$app/src/app/person.component.ts", "")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
    }

    private fun install(
        app: String,
        version: String,
        includeSelect: Boolean = true,
    ) {
        val v5 = version.startsWith("5.")
        val root = "apps/$app/node_modules"
        val core = "$root/@taiga-ui/core"
        val kit = "$root/@taiga-ui/kit"
        myFixture.addFileToProject("apps/$app/project.json", """{"projectType":"application"}""")
        myFixture.addFileToProject("apps/$app/package.json", """{"name":"$app"}""")
        for (pkg in listOf("@angular/core", "@angular/forms", "@taiga-ui/core", "@taiga-ui/kit")) {
            myFixture.addFileToProject(
                "$root/$pkg/package.json",
                """{"name":"$pkg","version":"$version","types":"index.d.ts"}""",
            )
        }
        myFixture.addFileToProject("$root/@angular/core/index.d.ts", "export declare class Component {}")
        myFixture.addFileToProject(
            "$root/@angular/forms/index.d.ts",
            "export declare class FormControl {} export declare class ReactiveFormsModule {}",
        )
        myFixture.addFileToProject("$core/index.d.ts", "export declare class TuiTextfield {}")
        val select = if (includeSelect) "export declare class TuiSelect {}" else ""
        myFixture.addFileToProject(
            "$kit/index.d.ts",
            "export declare class TuiChevron {} export declare class TuiDataListWrapper {} $select",
        )
        val directive = if (v5) "TuiDropdownContent" else "TuiTextfieldDropdownDirective"
        val field = "$core/components/textfield/textfield"
        val dropdown = if (v5) "$core/portals/dropdown/dropdown-content" else "$field-dropdown"
        val attr = if (v5) "tuiDropdown" else "tuiTextfieldDropdown"
        myFixture.addFileToProject("$field.d.ts", "typeof TuiTextfieldComponent, typeof $directive")
        myFixture.addFileToProject("$field.component.d.ts", "tui-textfield:not([multi])")
        myFixture.addFileToProject("$dropdown.directive.d.ts", "ng-template[$attr]")
        myFixture.addFileToProject("$kit/components/select/select.d.ts", "typeof TuiSelectDirective")
        myFixture.addFileToProject("$kit/components/select/select.directive.d.ts", "input[tuiSelect]")
        myFixture.addFileToProject("$kit/directives/chevron/chevron.directive.d.ts", "[tuiChevron]")
        val wrapper = "$kit/components/data-list-wrapper/data-list-wrapper"
        val bundle = if (v5) wrapper else "$wrapper.module"
        myFixture.addFileToProject("$bundle.d.ts", "typeof TuiDataListWrapperComponent")
        val marker = if (v5) "" else "[new]"
        myFixture.addFileToProject(
            "$wrapper.component.d.ts",
            """tui-data-list-wrapper:not([labels])$marker "alias": "items" """,
        )
    }
}
