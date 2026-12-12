package org.taigaui.designtokens.icons

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.taigaui.designtokens.documentation.TaigaDocumentationAngularFixture
import java.nio.file.Files
import java.nio.file.Path

class UnknownTaigaIconInspectionTest : BasePlatformTestCase() {
    private lateinit var root: Path

    override fun setUp() {
        super.setUp()
        root = Files.createTempDirectory("taiga-icon-inspection")
        write("angular.json", """{"projects":{"demo":{"projectType":"application","root":"","sourceRoot":"src"}}}""")
        write("package.json", """{"dependencies":{"@angular/core":"17.3.0","@taiga-ui/core":"5.18.0"}}""")
        write("node_modules/@angular/core/package.json", """{"name":"@angular/core","types":"index.d.ts"}""")
        write("node_modules/@angular/core/index.d.ts", TaigaDocumentationAngularFixture.CORE_DECLARATIONS)
        write(
            "node_modules/@taiga-ui/core/package.json",
            """{"name":"@taiga-ui/core","version":"5.18.0","types":"index.d.ts"}""",
        )
        write("node_modules/@taiga-ui/core/index.d.ts", TaigaDocumentationAngularFixture.TAIGA_DECLARATIONS)
        write("node_modules/@taiga-ui/icons/package.json", """{"name":"@taiga-ui/icons","version":"5.18.0"}""")
        write("node_modules/@taiga-ui/icons/src/eye.svg", "<svg/>")
        write("src/component.ts", TaigaDocumentationAngularFixture.CONSUMER)
        myFixture.enableInspections(UnknownTaigaIconInspection())
    }

    override fun tearDown() {
        try {
            root.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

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
        write("src/component.html", template)
        val directory = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root))
        directory.refresh(false, true)
        PsiTestUtil.addContentRoot(myFixture.module, directory)
        val file = requireNotNull(directory.findFileByRelativePath("src/component.html"))
        myFixture.configureFromExistingVirtualFile(file)
        val findings =
            myFixture
                .doHighlighting()
                .filter { it.description?.contains("is absent from the local") == true }
        val warning = findings.single()
        assertTrue(warning.description.orEmpty().contains("@taiga-ui/icons"))
        assertEquals("@tui.eyee", template.substring(warning.startOffset, warning.endOffset))
        assertEquals(template, myFixture.editor.document.text)
    }

    private fun write(
        name: String,
        content: String,
    ) {
        val file = root.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, content.trimIndent())
    }
}
