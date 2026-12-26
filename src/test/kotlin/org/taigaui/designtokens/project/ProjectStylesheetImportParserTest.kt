package org.taigaui.designtokens.project

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.index.StylesheetImportParser
import java.nio.file.Files
import java.nio.file.Path

class ProjectStylesheetImportParserTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `commented and quoted imports cannot introduce local overrides`() {
        val root = temporary.newFolder("workspace").toPath()
        val source = root.resolve("styles.scss")
        val actual = Files.writeString(root.resolve("_actual.scss"), ":root { --tui-test: green; }")

        for (name in listOf("block", "line", "inline", "string")) {
            Files.writeString(root.resolve("_$name.scss"), ":root { --tui-test: red; }")
        }

        Files.writeString(
            source,
            """
            /* @use './block'; */
            // @forward './line';
            @use /* './inline'; */ './actual';
            .test { content: "@import './string';"; }
            """.trimIndent(),
        )

        val cache = cache()
        val resolver = ProjectStylesheetImportResolver(cache::imports)

        assertEquals(listOf("./actual"), cache.imports(source))
        assertEquals(listOf(actual), resolver.resolveImports(source, root, root))
    }

    @Test
    fun `active imports survive external urls and comment markers inside quoted paths`() {
        val root = temporary.newFolder("workspace").toPath()
        val source =
            Files.writeString(
                root.resolve("styles.less"),
                """
                // @import './ignored.less';
                @import url(https://example.test/remote.css); @import (reference) './actual.less';
                @import "./base.css", './theme.less';
                @use "./tokens.scss";
                @forward './forwarded';
                @import url(./url-theme.css);
                @import "./directory/*name*/theme.css";
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                "https://example.test/remote.css",
                "./actual.less",
                "./base.css",
                "./theme.less",
                "./tokens.scss",
                "./forwarded",
                "./url-theme.css",
                "./directory/*name*/theme.css",
            ),
            cache().imports(source),
        )
    }

    @Test
    fun `CSS keeps double slash in URL and ignores block comments and strings`() {
        val root = temporary.newFolder("workspace").toPath()
        val source =
            Files.writeString(
                root.resolve("styles.css"),
                """
                @import url(//example.test/remote.css); @import './actual.css';
                /* @import './comment.css'; */
                .test { content: "say \"hello\" @import './string.css';"; }
                """.trimIndent(),
            )

        assertEquals(listOf("//example.test/remote.css", "./actual.css"), cache().imports(source))
    }

    @Test
    fun `unterminated block comment does not create an import`() {
        assertEquals(
            listOf("./actual.css"),
            StylesheetImportParser.parse("@import './actual.css'; /* @import './ignored.css';"),
        )
    }

    private fun cache() =
        ProjectStylesheetImportCache(
            readText = { path: Path -> Files.readString(path) },
            modificationStampProvider = ProjectStylesheetModificationStampProvider { 1L },
        )
}
