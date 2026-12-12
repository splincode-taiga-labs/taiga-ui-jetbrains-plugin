package org.taigaui.designtokens.icons

import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.taigaui.designtokens.documentation.TaigaDocumentationAngularFixture
import java.nio.file.Path

@RunWith(JUnit4::class)
class UnknownTaigaIconInspectionTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    override fun setUp() {
        super.setUp()
        TaigaDocumentationAngularFixture.install(myFixture)
        myFixture.addFileToProject(
            "node_modules/@taiga-ui/icons/package.json",
            """{"name":"@taiga-ui/icons","version":"5.18.0"}""",
        )
        myFixture.addFileToProject("node_modules/@taiga-ui/icons/src/eye.svg", "<svg/>")
        myFixture.enableInspections(UnknownTaigaIconInspection())
    }

    @Test
    fun testQuickFixPreservesAngularQuotesAndSupportsUndo() {
        val template = """<button tuiButton size="m" [iconEnd]="'@tui.eyee'">Show</button>"""
        val file = myFixture.addFileToProject("src/component.html", template)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(template.indexOf("eyee"))
        myFixture.doHighlighting()
        myFixture.launchAction(myFixture.findSingleIntention("Replace with @tui.eye"))
        assertEquals(template.replace("eyee", "eye"), myFixture.editor.document.text)
        myFixture.performEditorAction("\$Undo")
        assertEquals(template, myFixture.editor.document.text)
    }

    @Test
    fun testSuggestionsAreBoundedSafeAndScopedToTheSameGroup() {
        val names = listOf("add", "and", "odd", "aid", "bad", "add'", "a.dd", "remove")
        val source = IconSvgSource.Local(Path.of("test.svg"))
        val catalog =
            IconCatalog(
                names.map { IconCatalogEntry("@tui.actions.$it", source) } +
                    IconCatalogEntry("@tui.other.add", source),
            )
        assertEquals(
            listOf("@tui.actions.add", "@tui.actions.aid", "@tui.actions.and"),
            catalog.suggestions("@tui.actions.ad"),
        )
        assertEmpty(catalog.suggestions("@tui.actions.unrelated"))
        assertEmpty(catalog.suggestions("@tui.unknown.add"))
    }

    @Test
    fun testChecksOnlyStaticImportedIconInputsAndHighlightsTheLiteral() {
        val template =
            """
            <button tuiButton size="m" iconEnd="@tui.eye">Known</button>
            <button tuiButton size="m" [iconEnd]="'@tui.eyee'">Typo</button>
            <button tuiButton size="m" [iconEnd]="'@tui.' + hint">Dynamic</button>
            <button tuiButton size="m" iconEnd="{{hint}}">Interpolation</button>
            <button tuiButton size="m" iconEnd="assets/local.svg">Local</button>
            <button iconEnd="@tui.unrelated">Other</button>
            """.trimIndent()
        val file = myFixture.addFileToProject("src/component.html", template)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val findings =
            myFixture
                .doHighlighting()
                .filter { it.description?.contains("is absent from the local") == true }
        val warning = findings.single()
        assertTrue(warning.description.orEmpty().contains("@taiga-ui/icons"))
        assertEquals("@tui.eyee", template.substring(warning.startOffset, warning.endOffset))
        assertEquals(template, myFixture.editor.document.text)
    }
}
