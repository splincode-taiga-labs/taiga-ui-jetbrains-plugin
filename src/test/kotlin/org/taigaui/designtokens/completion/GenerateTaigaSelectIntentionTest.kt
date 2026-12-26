package org.taigaui.designtokens.completion

import com.intellij.modcommand.ActionContext
import com.intellij.modcommand.ModCommand
import com.intellij.modcommand.ModCommandExecutor
import com.intellij.modcommand.ModUpdateFileText
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.taigaui.designtokens.imports.verifyInstalledExports

@RunWith(JUnit4::class)
class GenerateTaigaSelectIntentionTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    private val action = GenerateTaigaSelectIntention()

    @Test
    fun testNativeActionAndUndoInMixedWorkspace() {
        install("four", "4.69.0")
        install("five", "5.36.0")
        for ((app, release) in listOf("four" to "4.69.0", "five" to "5.36.0")) {
            open(app)
            checkExports()
            assertEquals(release, myFixture.file.verifiedSelectContract()?.version)
            val intention = myFixture.findSingleIntention("Generate Taiga UI person Select ($release)")
            assertEquals("", myFixture.editor.document.text)
            val context = context()
            val command = action.perform(context)
            assertTrue("Expected a file edit for $app, got $command", command is ModUpdateFileText)
            ModCommandExecutor.executeInteractively(context, intention.text, myFixture.editor) { command }
            val code = awaitDocument { it.isNotEmpty() }
            assertTrue("Expected a component in $app, got $code", code.contains("export class PersonSelectComponent"))
            val wrapper = requireNotNull(Regex("""<tui-data-list-wrapper\b[^>]*>""").find(code)).value
            assertEquals(app == "four", Regex("""\*tuiTextfieldDropdown(?=\s|/?>)""").containsMatchIn(wrapper))
            assertEquals(app == "four", Regex("""\snew(?=\s|/?>)""").containsMatchIn(wrapper))
            assertEquals(app == "five", Regex("""\*tuiDropdown(?=\s|/?>)""").containsMatchIn(wrapper))
            myFixture.performEditorAction("\$Undo")
            assertEquals("", awaitDocument { it.isEmpty() })
        }
    }

    @Test
    fun testCompatibleReleaseAndContradictoryDeclarations() {
        install("compatible", "5.18.0")
        open("compatible")
        assertNotNull(action.getPresentation(context()))
        val path = "apps/compatible/node_modules/@taiga-ui/core/components/textfield/textfield.d.ts"
        val file = myFixture.findFileInTempDir(path)
        WriteCommandAction.runWriteCommandAction(project) {
            VfsUtil.saveText(
                file,
                "export declare const TuiTextfield: readonly [typeof TuiTextfieldComponent, " +
                    "typeof TuiTextfieldDropdownDirective];",
            )
        }
        assertNull(action.getPresentation(context()))
        assertEquals(ModCommand.nop(), action.perform(context()))
    }

    @Test
    fun testChangedFilePreservesExistingImports() {
        install("app", "4.112.0")
        open("app")
        checkExports()
        val context = context()
        assertNotNull(action.getPresentation(context))
        val existing = "import {Component} from '@angular/core';"
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(existing) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertEquals(ModCommand.nop(), action.perform(context))
        assertEquals(existing, myFixture.editor.document.text)
    }

    @Test
    fun testUnavailableExportAndPrerelease() {
        install("partial", "4.69.0", includeSelect = false)
        install("unknown", "5.36.0-rc.1")
        for (app in listOf("partial", "unknown")) {
            open(app)
            assertNull(action.getPresentation(context()))
        }
    }

    private fun awaitDocument(ready: (String) -> Boolean): String {
        val document = myFixture.editor.document
        repeat(500) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            if (ready(document.text)) return document.text
            Thread.sleep(10)
        }
        return document.text
    }

    private fun checkExports() {
        val file = myFixture.file
        val roots = requireNotNull(file.virtualFile.packageRoots())
        assertEquals(SELECT_IMPORTS, file.verifyInstalledExports(SELECT_IMPORTS, roots))
        assertNotNull(action.getPresentation(context()))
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
        val packages = listOf("@angular/core", "@angular/forms", "@taiga-ui/core", "@taiga-ui/kit")
        val core = "$root/@taiga-ui/core"
        val kit = "$root/@taiga-ui/kit"
        myFixture.addFileToProject("apps/$app/project.json", """{"projectType":"application"}""")
        myFixture.addFileToProject(
            "apps/$app/package.json",
            """
            {"name":"$app","dependencies":{"@angular/core":"22.2.6","@angular/forms":"22.2.6",
            "@taiga-ui/core":"$version","@taiga-ui/kit":"$version"}}
            """.trimIndent(),
        )
        myFixture.addFileToProject(
            "apps/$app/tsconfig.json",
            """{"compilerOptions":{"module":"ESNext","moduleResolution":"bundler"}}""",
        )
        for (pkg in packages) {
            val release = if (pkg.startsWith("@angular/")) "22.2.6" else version
            myFixture.addFileToProject(
                "$root/$pkg/package.json",
                """
                {"name":"$pkg","version":"$release","type":"module","types":"./index.d.ts",
                "exports":{".":{"types":"./index.d.ts","default":"./index.mjs"}}}
                """.trimIndent(),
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
        for (pkg in packages) {
            val file = myFixture.findFileInTempDir("$root/$pkg/index.d.ts")
            val declarations = file.contentsToByteArray().decodeToString()
            myFixture.addFileToProject("$root/$pkg/index.mjs", declarations.replace("declare ", ""))
        }
        val directive = if (v5) "TuiDropdownContent" else "TuiTextfieldDropdownDirective"
        val field = "$core/components/textfield/textfield"
        val dropdown = if (v5) "$core/portals/dropdown/dropdown-content" else "$field-dropdown"
        val attr = if (v5) "tuiDropdown" else "tuiTextfieldDropdown"
        myFixture.addFileToProject(
            "$field.d.ts",
            "export declare const TuiTextfield: readonly [typeof TuiTextfieldComponent, typeof $directive];",
        )
        myFixture.addFileToProject("$field.component.d.ts", "tui-textfield:not([multi])")
        myFixture.addFileToProject("$dropdown.directive.d.ts", "ng-template[$attr]")
        myFixture.addFileToProject("$kit/components/select/select.d.ts", "typeof TuiSelectDirective")
        myFixture.addFileToProject("$kit/components/select/select.directive.d.ts", "input[tuiSelect]")
        myFixture.addFileToProject("$kit/directives/chevron/chevron.directive.d.ts", "[tuiChevron]")
        val wrapper = "$kit/components/data-list-wrapper/data-list-wrapper"
        val bundle = if (v5) wrapper else "$wrapper.module"
        myFixture.addFileToProject("$bundle.d.ts", "typeof TuiDataListWrapperComponent")
        val plain = "tui-data-list-wrapper:not([labels])"
        val selector = if (v5) plain else "$plain, $plain[new]"
        myFixture.addFileToProject(
            "$wrapper.component.d.ts",
            """static ɵcmp: i0.ɵɵComponentDeclaration<TuiDataListWrapperComponent<any>, "$selector", never, """ +
                """{"items": {"alias": "items"}}>;""",
        )
    }
}
