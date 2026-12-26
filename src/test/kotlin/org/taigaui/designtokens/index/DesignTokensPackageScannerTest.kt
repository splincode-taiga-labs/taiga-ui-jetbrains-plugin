package org.taigaui.designtokens.index

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.packageinfo.DesignTokenSourcePackage
import org.taigaui.designtokens.packageinfo.DesignTokensPackage
import java.nio.file.Files
import java.nio.file.Path

class DesignTokensPackageScannerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `collects declarations from all supported package files`() {
        val packageRoot = temporaryFolder.newFolder("design-tokens").toPath()
        val css = createFile(packageRoot.resolve("a.css"))
        val less = createFile(packageRoot.resolve("themes/b.less"))
        createFile(packageRoot.resolve("index.js"))
        val declarationsByFile =
            mapOf(
                css.toAbsolutePath().normalize() to
                    listOf(declaration(css, "--tui-text-primary", "#000")),
                less.toAbsolutePath().normalize() to
                    listOf(
                        declaration(less, "--tui-text-primary", "#fff"),
                        declaration(less, "--tui-radius", "0.75rem"),
                    ),
            )
        val scanner =
            DesignTokensPackageScanner(
                sourceExtractor =
                    DesignTokenSourceExtractor { sourceFile ->
                        declarationsByFile[sourceFile].orEmpty()
                    },
            )
        val designTokensPackage =
            DesignTokensPackage(
                root = packageRoot,
                realRoot = packageRoot,
                version = "1.0.0",
            )

        val result = scanner.scan(designTokensPackage)
        val all = scanner.scanAll(designTokensPackage)

        assertEquals(result, all)
        assertEquals(
            listOf(
                "--tui-text-primary",
                "--tui-text-primary",
                "--tui-radius",
            ),
            result.map(DesignTokenDeclaration::name),
        )
        assertEquals(listOf("#000", "#fff", "0.75rem"), result.map(DesignTokenDeclaration::value))
    }

    @Test
    fun `commented installed imports do not activate unrelated public token declarations`() {
        val root = temporaryFolder.newFolder("installed").toPath()
        val proprietary = root.resolve("proprietary")
        val core = root.resolve("core")
        val entry = createFile(proprietary.resolve("main.less"))
        val active = createFile(core.resolve("active.less"))
        val unused = createFile(core.resolve("unused.less"))
        Files.writeString(
            entry,
            """
            /* @import '@taiga-ui/core/unused.less'; */
            // @import '@taiga-ui/core/unused.less';
            .demo { content: "@import '@taiga-ui/core/unused.less';"; }
            @import (reference) '@taiga-ui/core/active.less';
            """.trimIndent(),
        )
        Files.writeString(active, ":root { --tui-active: green; }")
        Files.writeString(unused, ":root { --tui-unused: red; }")
        val installation =
            DesignTokensPackage(
                root = proprietary,
                realRoot = proprietary,
                version = "1.0.0",
                sourcePackages =
                    listOf(
                        DesignTokenSourcePackage(
                            "@taiga-ui/proprietary",
                            proprietary,
                            proprietary,
                            "1.0.0",
                            listOf(proprietary),
                        ),
                        DesignTokenSourcePackage("@taiga-ui/core", core, core, "1.0.0", listOf(core)),
                    ),
            )
        val scanner = DesignTokensPackageScanner()

        assertEquals(listOf("--tui-active"), scanner.scan(installation).map(DesignTokenDeclaration::name))
        assertEquals(
            setOf("--tui-active", "--tui-unused"),
            scanner.scanAll(installation).map(DesignTokenDeclaration::name).toSet(),
        )
    }

    private fun createFile(path: Path): Path {
        Files.createDirectories(path.parent)
        Files.writeString(path, "fixture")

        return path
    }

    private fun declaration(
        sourceFile: Path,
        name: String,
        value: String,
    ): DesignTokenDeclaration =
        DesignTokenDeclaration(
            name = name,
            value = value,
            sourceFile = sourceFile.toAbsolutePath().normalize(),
            line = 1,
        )
}
