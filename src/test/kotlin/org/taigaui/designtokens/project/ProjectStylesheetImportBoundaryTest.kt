package org.taigaui.designtokens.project

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class ProjectStylesheetImportBoundaryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `local imports exclude nested dependency stylesheets`() {
        val workspace = temporary.newFolder("workspace").toPath()
        val app = workspace.resolve("apps/demo")
        val source = write(app.resolve("styles.scss"))
        val local = write(app.resolve("_theme.scss"))
        write(app.resolve("node_modules/pkg/theme.css"))
        val resolver =
            ProjectStylesheetImportResolver {
                listOf("./theme", "./node_modules/pkg/theme.css")
            }

        assertEquals(listOf(local), resolver.resolveImports(source, app, workspace))
    }

    @Test
    fun `local imports reject out of workspace and dependency symlink targets`() {
        val workspace = temporary.newFolder("workspace").toPath()
        val app = workspace.resolve("apps/demo")
        val source = write(app.resolve("styles.scss"))
        val local = write(workspace.resolve("shared/theme.scss"))
        val dependency = write(app.resolve("node_modules/pkg/theme.css"))
        val outside = write(temporary.newFolder("outside").toPath().resolve("theme.scss"))
        val localLink = app.resolve("shared.scss")

        assumeTrue(
            runCatching {
                Files.createSymbolicLink(localLink, local)
                Files.createSymbolicLink(app.resolve("external.scss"), outside)
                Files.createSymbolicLink(app.resolve("dependency.scss"), dependency)
                Files.createSymbolicLink(app.resolve("external-folder"), outside.parent)
            }.isSuccess,
        )

        val resolver =
            ProjectStylesheetImportResolver {
                listOf("./shared.scss", "./external.scss", "./dependency.scss", "./external-folder/theme.scss")
            }

        assertEquals(listOf(localLink), resolver.resolveImports(source, app, workspace))
    }

    private fun write(path: Path): Path {
        Files.createDirectories(path.parent)
        return Files.writeString(path, ":root {}")
    }
}
