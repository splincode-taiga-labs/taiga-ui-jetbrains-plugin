package org.taigaui.designtokens.migration

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class TaigaMigrationRevisionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `new Nx migration revision changes with CLI manifest and entry point`() {
        val root = workspace("nx.json")
        val manifest = root.resolve("node_modules/nx/package.json")
        write(manifest, """{"bin":{"nx":"./bin/nx.js"},"version":"22.0.0"}""")
        write(root.resolve("node_modules/nx/bin/nx.js"), "// original entry")
        val first = prepareNewTaigaMigration(root, root)
        assertEquals(first, prepareNewTaigaMigration(root, root))

        write(manifest, """{"bin":{"nx":"./bin/nx.js"},"version":"22.1.0"}""")
        val second = prepareNewTaigaMigration(root, root)
        assertNotEquals(first.revision, second.revision)

        write(root.resolve("node_modules/nx/bin/other.js"), "// original entry")
        write(manifest, """{"bin":{"nx":"./bin/other.js"},"version":"22.1.0"}""")
        val third = prepareNewTaigaMigration(root, root)
        assertNotEquals(second.revision, third.revision)
        assertNotEquals(second.workspace.script, third.workspace.script)
    }

    @Test
    fun `new Angular migration revision changes when entry contents change at same path`() {
        val root = workspace("angular.json")
        val script = root.resolve("node_modules/@angular/cli/bin/ng.js")
        write(script, "// original entry")
        val first = prepareNewTaigaMigration(root, root)

        write(script, "// replaced entry")
        val second = prepareNewTaigaMigration(root, root)
        assertEquals(first.workspace, second.workspace)
        assertNotEquals(first.revision, second.revision)

        write(script, "// original entry")
        assertEquals(first, prepareNewTaigaMigration(root, root))
    }

    @Test
    fun `saved Nx migration revision changes when entry contents change at same path`() {
        val root = workspace("nx.json")
        write(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./bin/nx.js"}}""")
        val script = root.resolve("node_modules/nx/bin/nx.js")
        write(script, "// original entry")
        write(
            root.resolve("migrations.json"),
            """{"migrations":[{"package":"@taiga-ui/cdk","name":"updateToV5","version":"5.0.0"}]}""",
        )
        val first = prepareExistingNxMigration(root, root)
        assertEquals(first, prepareExistingNxMigration(root, root))

        write(script, "// replaced entry")
        val second = prepareExistingNxMigration(root, root)
        assertEquals(first.workspace, second.workspace)
        assertNotEquals(first.revision, second.revision)
    }

    @Test
    fun `Nx entry outside the installed CLI package is still rejected`() {
        val root = workspace("nx.json")
        write(root.resolve("node_modules/outside.js"), "// outside")
        write(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"../outside.js"}}""")

        assertThrows(IllegalStateException::class.java) { prepareNewTaigaMigration(root, root) }
    }

    @Test
    fun `new migration rejects a different installed package aliased to cdk`() {
        val root = workspace("angular.json")
        write(root.resolve("node_modules/@angular/cli/bin/ng.js"), "")
        val manifest = root.resolve("node_modules/@taiga-ui/cdk/package.json")
        write(manifest, """{"name":"@taiga-ui/core","version":"4.69.0"}""")

        assertThrows(IllegalStateException::class.java) { prepareTaigaMigration(root, root) }

        write(manifest, """{"name":"@taiga-ui/cdk","version":"4.69.0"}""")
        assertEquals(root.toRealPath(), prepareTaigaMigration(root, root).root)
    }

    @Test
    fun `migration cannot report v5 success for a different package aliased to cdk`() {
        val root = workspace("angular.json")
        write(root.resolve("node_modules/@angular/cli/bin/ng.js"), "")
        val plan = prepareTaigaMigration(root, root)
        val manifest = root.resolve("node_modules/@taiga-ui/cdk/package.json")
        val commands = mutableListOf<List<String>>()

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                plan.run { arguments ->
                    commands.add(arguments)
                    write(manifest, """{"name":"@taiga-ui/core","version":"5.37.0"}""")
                }
            }
        }

        assertEquals(listOf(TaigaMigrationCli.ANGULAR.updateArguments), commands)
        write(manifest, """{"name":"@taiga-ui/cdk","version":"5.37.0"}""")
        plan.checkInstalledV5()
    }

    @Test
    fun `saved Nx migration plan accepts exact byte limit and rejects larger input`() {
        val root = workspace("nx.json")
        write(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./bin/nx.js"}}""")
        write(root.resolve("node_modules/nx/bin/nx.js"), "")
        val plan = root.resolve("migrations.json")
        val content = migrationJson.padEnd(4 * 1024 * 1024)

        write(plan, content)
        assertEquals(content, prepareExistingNxMigration(root, root).snapshot)

        write(plan, "$content ")
        assertThrows(IllegalStateException::class.java) { prepareExistingNxMigration(root, root) }
    }

    @Test
    fun `oversized generated Nx plan cannot start the second CLI phase`() {
        val root = workspace("nx.json")
        write(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./bin/nx.js"}}""")
        write(root.resolve("node_modules/nx/bin/nx.js"), "")
        val plan = prepareTaigaMigration(root, root)
        val commands = mutableListOf<List<String>>()

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                plan.run { arguments ->
                    commands.add(arguments)
                    if (commands.size == 1) {
                        write(plan.migrationsFile, migrationJson.padEnd(4 * 1024 * 1024 + 1))
                    }
                }
            }
        }

        assertEquals(listOf(TaigaMigrationCli.NX.updateArguments), commands)
    }

    @Test
    fun `new migration rejects oversized workspace manifest`() = rejectsOversizedNewManifest("package.json")

    @Test
    fun `new migration rejects oversized Angular CLI manifest`() =
        rejectsOversizedNewManifest("node_modules/@angular/cli/package.json")

    private fun rejectsOversizedNewManifest(path: String) {
        val root = workspace("angular.json")
        write(root.resolve("node_modules/@angular/cli/bin/ng.js"), "")
        val manifest = root.resolve(path)
        val content = "{}".padEnd(1024 * 1024)
        write(manifest, content)
        prepareNewTaigaMigration(root, root)

        write(manifest, "$content ")
        val error = assertThrows(IllegalStateException::class.java) { prepareNewTaigaMigration(root, root) }
        assertEquals(true, error.message?.contains("1 MiB limit"))
    }

    @Test
    fun `saved migration rejects oversized Nx CLI manifest`() =
        rejectsOversizedSavedManifest("node_modules/nx/package.json", """{"bin":{"nx":"./bin/nx.js"}}""")

    @Test
    fun `saved migration rejects oversized CDK manifest`() =
        rejectsOversizedSavedManifest(
            "node_modules/@taiga-ui/cdk/package.json",
            """{"name":"@taiga-ui/cdk","version":"5.37.0"}""",
        )

    private fun rejectsOversizedSavedManifest(
        path: String,
        json: String,
    ) {
        val root = workspace("nx.json")
        write(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./bin/nx.js"}}""")
        write(root.resolve("node_modules/nx/bin/nx.js"), "")
        write(root.resolve("migrations.json"), migrationJson)
        val manifest = root.resolve(path)
        val content = json.padEnd(1024 * 1024)
        write(manifest, content)
        prepareExistingNxMigration(root, root)

        write(manifest, "$content ")
        val error = assertThrows(IllegalStateException::class.java) { prepareExistingNxMigration(root, root) }
        assertEquals(true, error.message?.contains("1 MiB limit"))
    }

    private val migrationJson =
        """{"migrations":[{"package":"@taiga-ui/cdk","name":"updateToV5","version":"5.0.0"}]}"""

    private fun workspace(config: String): Path {
        val root = temporaryFolder.root.toPath()
        write(root.resolve(config), "{}")
        write(root.resolve("package.json"), "{}")
        write(
            root.resolve("node_modules/@taiga-ui/cdk/package.json"),
            """{"name":"@taiga-ui/cdk","version":"4.69.0"}""",
        )

        return root
    }

    private fun write(
        file: Path,
        content: String,
    ) {
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
    }
}
