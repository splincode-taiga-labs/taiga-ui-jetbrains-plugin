package org.taigaui.designtokens.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.availableTaigaCli
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class CliAcceptanceTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val root by lazy { temporary.root.toPath() }
    private val cache by lazy { root.resolve("cache") }

    @Test
    fun `mixed workspace selects versions and diagnoses mismatches`() {
        val legacy = app("legacy", "4.110.0")
        val modern = app("modern", "5.34.1")
        write(root.resolve("nx.json"), "{}")
        packageVersion(modern, "cdk", "5.33.0")
        for ((path, version) in listOf(legacy to "4.110.0", modern to "5.34.1")) {
            val api = call("api", "tui-button", "--project", path.toString())
            assertEquals(0, api.code)
            assertEquals(version, api.data.string("installedVersion"))
            assertEquals("components/button", api.data.string("sectionId"))
            assertTrue(
                api.data
                    .getValue("documentedInputs")
                    .jsonArray
                    .isNotEmpty(),
            )
            val search = call("search", "tuiButton", "--limit", "1", "--project", path.toString())
            val match =
                search.data
                    .getValue("matches")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("components/button", match.string("sectionId"))
        }
        val doctor = call("doctor", "--project", modern.toString()).data
        val workspace = doctor.getValue("workspace").jsonObject
        assertTrue(workspace.getValue("mixed").jsonPrimitive.boolean)
        assertEquals(
            listOf(4, 5),
            workspace.getValue("apps").jsonArray.map {
                it.jsonObject
                    .getValue("major")
                    .jsonPrimitive.int
            },
        )
        val mismatch = doctor.getValue("packages").jsonArray.first { it.jsonObject.string("name") == "@taiga-ui/cdk" }
        assertEquals("5.34.1", mismatch.jsonObject.string("expectedVersion"))
    }

    @Test
    fun `installed CSS token search retains declarations after slash values`() {
        val app = app("css-slashes", "5.34.1")
        packageVersion(app, "design-tokens", "0.310.0")
        write(
            app.resolve("node_modules/@taiga-ui/design-tokens/styles.css"),
            ":root { --tui-source: //cdn.example.test; --tui-background-main: green; }",
        )
        val result = call("tokens", "search", "background-main", "--project", app.toString())

        assertEquals(0, result.code)
        assertEquals(
            "--tui-background-main",
            result.data
                .getValue("matches")
                .jsonArray
                .single()
                .jsonObject
                .string("name"),
        )
    }

    @Test
    fun `canonical core selects the documentation major despite npm aliases`() {
        for ((canonical, aliased) in listOf("4.69.0" to "5.37.0", "5.37.0" to "4.69.0")) {
            val app = app("alias-$canonical", canonical)
            write(
                app.resolve("package.json"),
                """{"dependencies":{"@taiga-ui/core":"$canonical","@taiga-ui/core-previous":"npm:@taiga-ui/core@$aliased"}}""",
            )
            write(
                app.resolve("node_modules/@taiga-ui/core-previous/package.json"),
                """{"name":"@taiga-ui/core","version":"$aliased"}""",
            )

            val api = call("api", "components/button", "--project", app.toString())

            assertEquals(0, api.code)
            assertEquals(canonical, api.data.string("installedVersion"))
            assertEquals(
                canonical.substringBefore('.'),
                api.data
                    .getValue("documentation")
                    .jsonObject
                    .string("major"),
            )
        }
    }

    @Test
    fun `offline catalog reads and blocked refresh dispatch no network requests`() {
        val app = app("modern", "5.34.1")
        packageVersion(app, "proprietary", "5.34.1")
        write(
            cache.resolve("icons/cdn-v1.json"),
            """{"icons":{"fancy/medium":["arrow-left","arrow-right"],"..":["ignored"]}}""",
        )
        val invalid = cache.resolve("documentation/v5-llms-full.txt")
        write(invalid, "invalid snapshot")
        val before = NetworkRequestDiagnostics.snapshot()
        val context = call("context", "--project", app.toString()).data
        val compact = call("context", "--compact", "--project", app.toString()).data
        assertEquals(context - setOf("checklist", "commonMistakes"), compact - "guidanceOmitted")
        assertTrue(compact.toString().length < context.toString().length)
        assertEquals("BUNDLED", context.getValue("documentation").jsonObject.string("origin"))
        val examples = call("examples", "components/button", "--project", app.toString())
        assertEquals(0, examples.code)
        assertTrue(
            examples.data
                .getValue("results")
                .jsonArray
                .single()
                .jsonObject
                .string("example")
                .isNotBlank(),
        )
        val icons = call("icons", "search", "arrow", "--project", app.toString(), "--limit", "1")
        assertEquals(
            2,
            icons.data
                .getValue("total")
                .jsonPrimitive.int,
        )
        assertEquals(
            1,
            icons.data
                .getValue("matches")
                .jsonArray.size,
        )
        assertEquals(4, call("cache", "update", "all").code)
        assertEquals(before, NetworkRequestDiagnostics.snapshot())
        assertEquals("invalid snapshot", Files.readString(invalid))
    }

    @Test
    fun `explicit CDN search works without either icon package`() {
        val app = app("public", "5.34.1")
        write(cache.resolve("icons/cdn-v1.json"), """{"icons":{"fancy/medium":["arrow-left"]}}""")
        assertEquals(1, call("icons", "search", "arrow", "--project", app.toString()).code)
        assertEquals(0, call("icons", "search", "arrow", "--cdn", "--project", app.toString()).code)
    }

    @Test
    fun `installed token search ignores comments and returns declaration names`() {
        val app = app("modern", "5.34.1")
        packageVersion(app, "design-tokens", "0.310.0")
        write(
            app.resolve("node_modules/@taiga-ui/design-tokens/styles.css"),
            "/* --tui-background-fake: red */ :root { --tui-background-main: #fff; }",
        )
        val result = call("tokens", "search", "background", "--project", app.toString())
        assertEquals(0, result.code)
        assertEquals("installed_declarations", result.data.string("scope"))
        val token =
            result.data
                .getValue("matches")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("--tui-background-main", token.string("name"))
    }

    @Test
    fun `installed token search excludes properties mentioned only in feature and style queries`() {
        val app = app("conditionals", "5.34.1")
        packageVersion(app, "design-tokens", "0.310.0")
        write(
            app.resolve("node_modules/@taiga-ui/design-tokens/styles.css"),
            """
            @supports (--tui-background-probe: red) { :root { --tui-background-main: #fff; } }
            @container style(--tui-background-query: blue) { .item { --tui-background-card: white; } }
            """.trimIndent(),
        )

        val result = call("tokens", "search", "background", "--project", app.toString())

        assertEquals(0, result.code)
        assertEquals(
            listOf("--tui-background-card", "--tui-background-main"),
            result.data
                .getValue("matches")
                .jsonArray
                .map { it.jsonObject.string("name") },
        )
        assertEquals(1, call("tokens", "search", "background-probe", "--project", app.toString()).code)
    }

    @Test
    fun `invalid arguments and unavailable data produce distinct exits`() {
        assertEquals(0, call("--help").code)
        val version = call("--version")
        assertEquals(0, version.code)
        assertTrue(version.data.string("version").isNotBlank())
        assertEquals(version, call("--offline", "--version"))
        assertEquals(2, call("--version", "--", "unexpected").code)
        assertEquals(2, call("search", "--limit", "0").code)
        assertEquals(2, call("search", "--version", "6").code)
        assertEquals(2, call("search", "--version").code)
        assertEquals(2, call("api", "button", "--unknown").code)
        assertEquals(1, call("search", "missing", "--project", root.toString()).code)
        val docs = call("search", "input-number", "--version", "4", "--project", root.toString())
        assertEquals(0, docs.code)
        assertEquals(
            "4",
            docs.data
                .getValue("documentation")
                .jsonObject
                .string("major"),
        )
    }

    @Test
    fun `standalone CLI rejects IDE mutation commands without changing the workspace`() {
        val app = app("modern", "5.34.1")
        write(app.resolve("card.css"), ".card { color: #fff; }")
        Files.createDirectories(cache)
        val before = snapshot()
        val network = NetworkRequestDiagnostics.snapshot()

        val commands =
            listOf(
                listOf("migration", "run"),
                listOf("migration", "inspect", "--apply"),
                listOf("apply-folder-colors"),
                listOf("apply-deprecated-tokens"),
                listOf("apply-import-fixes"),
            )
        for (command in commands) {
            assertEquals(command.toString(), 2, call(*command.toTypedArray(), "--project", app.toString()).code)
        }
        assertEquals(before, snapshot())
        assertEquals(network, NetworkRequestDiagnostics.snapshot())
    }

    @Test
    fun `version override browses the catalog with only the icons package installed`() {
        val app = root.resolve("icons-only")
        packageVersion(app, "icons", "5.18.0")
        assertEquals(1, call("api", "components/button", "--project", app.toString()).code)
        assertEquals(0, call("api", "components/button", "--version", "5", "--project", app.toString()).code)
    }

    @Test
    fun `migration inspection previews commands without running the local CLI`() {
        val app = app("legacy", "4.110.0")
        write(app.resolve("nx.json"), "{}")
        write(app.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./dist/bin/nx.js"}}""")
        write(app.resolve("node_modules/nx/dist/bin/nx.js"), "throw 'must not execute';")
        write(app.resolve("node_modules/.bin/nx.cmd"), "@exit /b 99")
        write(app.resolve("node_modules/.bin/nx"), "exit 99")
        packageVersion(app, "cdk", "4.110.0")
        val source = app.resolve("apps/payroll/src/main.ts")
        write(source, "")
        val preview = call("migration", "inspect", "--project", source.toString())
        assertEquals(0, preview.code)
        assertEquals("available", preview.data.string("status"))
        assertEquals(
            2,
            preview.data
                .getValue("commands")
                .jsonArray.size,
        )
        val plan = app.resolve("migrations.json")
        assertFalse(Files.exists(plan))
        write(plan, """{"migrations":[{"package":"@taiga-ui/cdk","name":"updateToV5","version":"5.0.0"}]}""")
        val existing = call("migration", "inspect", "--project", source.toString())
        assertEquals(0, existing.code)
        assertEquals("existing", existing.data.string("status"))
        write(plan, "{invalid")
        assertEquals(1, call("migration", "inspect", "--project", app.toString()).code)
        assertEquals("{invalid", Files.readString(plan))

        Files.delete(plan)
        Files.delete(app.resolve("node_modules/nx/package.json"))
        val missing = call("migration", "inspect", "--project", source.toString())
        assertEquals(1, missing.code)
        assertTrue(missing.data.string("message").contains("local nx CLI"))
    }

    @Test
    fun `migration resolves a symlinked Nx package from its installed bin metadata`() {
        val app = app("pnpm", "4.110.0")
        write(app.resolve("nx.json"), "{}")
        packageVersion(app, "cdk", "4.110.0")
        val nx = app.resolve("node_modules/.pnpm/nx/node_modules/nx")
        write(nx.resolve("package.json"), """{"bin":"./bin/nx.js"}""")
        write(nx.resolve("bin/nx.js"), "")
        val link = app.resolve("node_modules/nx")
        try {
            Files.createSymbolicLink(link, link.parent.relativize(nx))
        } catch (error: IOException) {
            assumeNoException(error)
        } catch (error: UnsupportedOperationException) {
            assumeNoException(error)
        }

        val preview = call("migration", "inspect", "--project", app.toString())
        assertEquals(0, preview.code)
        assertEquals("nx", preview.data.string("cli"))
    }

    @Test
    fun `cache status distinguishes stale CDN data and filters documentation versions`() {
        val iconFile = cache.resolve("icons/cdn-v1.json")
        write(iconFile, """{"icons":{"fancy/medium":["arrow-left"]}}""")
        Files.setLastModifiedTime(
            iconFile,
            java.nio.file.attribute.FileTime
                .fromMillis(0),
        )
        val all = call("cache", "status").data
        assertEquals(2, all.getValue("documentation").jsonArray.size)
        assertFalse(
            all
                .getValue("cdnIcons")
                .jsonObject
                .getValue("fresh")
                .jsonPrimitive.boolean,
        )
        val legacy = call("cache", "status", "--version", "4")
        assertEquals(0, legacy.code)
        val docs =
            legacy.data
                .getValue("documentation")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("4", docs.string("major"))
        assertEquals("BUNDLED", docs.getValue("documentation").jsonObject.string("origin"))
        assertEquals(2, call("cache", "status", "invalid").code)
        assertEquals(2, call("cache", "status", "icons", "--version", "5").code)
    }

    @Test
    fun `doctor does not advertise an oversized documentation cache`() {
        val app = app("large-docs", "5.37.0")
        val file = cache.resolve("documentation/v5-llms-full.txt")
        val maxBytes = 4 * 1024 * 1024

        fun status(): String =
            call("doctor", "--project", app.toString())
                .data
                .getValue("sources")
                .jsonObject
                .string("documentation")

        write(file, "# components/Button\n- **Package**: `CORE`\n")
        val content = Files.readString(file)
        write(file, content + "a".repeat(maxBytes - content.length))
        assertEquals("ON_DISK", status())
        Files.writeString(file, "a", java.nio.file.StandardOpenOption.APPEND)

        assertEquals("NOT_CACHED", status())
        val docs =
            call("cache", "status", "--version", "5")
                .data
                .getValue("documentation")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("BUNDLED", docs.getValue("documentation").jsonObject.string("origin"))
    }

    @Test
    fun `doctor excludes linked apps and finds Angular project roots and skills`() {
        val outside = app("outside", "4.110.0")
        val workspace = root.resolve("workspace")
        packageVersion(workspace.resolve("apps/modern"), "core", "5.34.1")
        write(
            workspace.resolve("angular.json"),
            """{"projects":{"modern":{"root":"apps/modern"},"outside":{"root":"../outside"}}}""",
        )
        write(workspace.resolve(".agents/skills/taiga-ui/SKILL.md"), "# Taiga UI")
        write(workspace.resolve(".claude/skills/taiga-ui-review/SKILL.md"), "# Review Taiga UI")
        val linked = runCatching { Files.createSymbolicLink(workspace.resolve("linked"), outside) }
        assumeTrue("Creating directory symlinks requires host permission", linked.isSuccess)
        val result = call("doctor", "--project", workspace.toString())
        assertEquals(0, result.code)
        val report = result.data.getValue("workspace").jsonObject
        assertFalse(report.getValue("mixed").jsonPrimitive.boolean)
        assertEquals(
            "apps/modern",
            report
                .getValue("apps")
                .jsonArray
                .single()
                .jsonObject
                .string("path"),
        )
        val skills =
            result.data
                .getValue("integrations")
                .jsonObject
                .getValue("skills")
                .jsonArray
        assertEquals(listOf("taiga-ui", "taiga-ui-review"), skills.map { it.jsonPrimitive.content })
    }

    @Test
    fun `launcher detection does not execute the program`() {
        val bin = Files.createDirectories(root.resolve("bin"))
        val windows = File.separatorChar == '\\'
        val launcher = bin.resolve(if (windows) "taiga.bat" else "taiga")
        write(launcher, "not a runnable launcher")
        if (!windows) assertTrue(launcher.toFile().setExecutable(true))
        assertTrue(availableTaigaCli(bin.toString()))
        assertFalse(availableTaigaCli(root.toString()))
        assertFalse(availableTaigaCli(null))
    }

    @Test
    fun `validation shares doctor mismatches and separates mixed scopes without writing`() {
        val legacy = app("apps/legacy", "4.69.0")
        val modern = app("apps/modern", "5.18.0")
        packageVersion(modern, "cdk", "5.17.0")
        val expected =
            call("doctor", "--project", modern.toString())
                .data
                .getValue("packages")
                .jsonArray
                .first { it.jsonObject.string("name") == "@taiga-ui/cdk" }
                .jsonObject
        val before = NetworkRequestDiagnostics.snapshot()
        val files = snapshot()
        val result = call("validate", "packages", "--project", root.toString())
        assertEquals(1, result.code)
        assertEquals("findings", result.data.string("status"))
        assertEquals(result, call("--project", root.toString(), "validate", "packages"))
        assertFalse(result.data.toString().contains(root.fileName.toString()))
        val finding =
            result.data
                .getValue("findings")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("TaigaPackageVersionMismatch", finding.string("id"))
        assertEquals("apps/modern/node_modules/@taiga-ui/cdk/package.json", finding.string("file"))
        assertEquals(expected.string("expectedVersion"), finding.string("expected"))
        assertEquals(expected.string("version"), finding.string("installed"))
        assertEquals(0, call("validate", "packages", "--project", legacy.toString()).code)
        assertEquals(before, NetworkRequestDiagnostics.snapshot())
        assertEquals(files, snapshot())
    }

    @Test
    fun `validation checks aligned addons without treating independent packages as mismatches`() {
        val app = app("app", "5.37.0")
        packageVersion(app, "addon-table", "4.69.0")
        packageVersion(app, "event-plugins", "5.2.1")
        val result = call("validate", "packages", "--project", app.toString())

        assertEquals(1, result.code)
        val finding =
            result.data
                .getValue("findings")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("TaigaPackageVersionMismatch", finding.string("id"))
        assertEquals("5.37.0", finding.string("expected"))
        assertEquals("4.69.0", finding.string("installed"))
        assertTrue(finding.string("file").orEmpty().endsWith("@taiga-ui/addon-table/package.json"))
    }

    @Test
    fun `unsupported template analysis and missing dependencies cannot pass validation`() {
        val app = app("app", "4.69.0")
        val partial = call("validate", "--project", app.toString())
        assertEquals(4, partial.code)
        assertEquals("incomplete", partial.data.string("status"))
        assertTrue(partial.data.toString().contains("TaigaSelectMissingOptionValue"))
        assertTrue(partial.data.toString().contains("requires_angular_psi"))
        assertTrue(partial.data.toString().contains("InternalTaigaUIDesignToken"))
        assertTrue(partial.data.toString().contains("UnknownTaigaUIIcon"))
        assertTrue(partial.data.toString().contains("TaigaIconButtonName"))
        assertTrue(partial.data.toString().contains("TaigaSelectName"))
        assertTrue(partial.data.toString().contains("requires_effective_styles"))
        write(app.resolve("package.json"), """{"dependencies":{"@taiga-ui/kit":"4.69.0"}}""")
        val missing = call("validate", "packages", "--project", app.toString())
        assertEquals(4, missing.code)
        assertTrue(missing.data.toString().contains("missing_dependency"))
        assertEquals(4, call("validate", "packages", "--project", temporary.newFolder().path).code)
        val invalid = call("validate", "--project", root.resolve("private-path").toString())
        assertEquals(2, invalid.code)
        assertFalse(invalid.data.toString().contains("private-path"))
        assertEquals(2, call("validate", "typo").code)
    }

    @Test
    fun `validation keeps unverified workspace discovery incomplete`() {
        val app = app("workspace", "5.18.0")
        val config = app.resolve("angular.json")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)
        write(config, """{"version":1}""")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)
        write(config, """{ /* Angular supports comments */ "version":1 }""")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)
        write(config, """{"projects":{}}""")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)
        write(config, """{"projects":{"demo":{"root":""}}}""")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)
        write(app.resolve("nx.json"), "{}")
        write(config, """{"projects":{"demo":""}}""")
        assertEquals(0, call("validate", "packages", "--project", app.toString()).code)

        val invalidConfigs =
            listOf(
                """{"projects":""",
                """{"projects":[]}""",
                """{"projects":{}} garbage""",
                """{"projects":{},}""",
                """{"projects":{"demo":{"root":42}}}""",
                """{"projects":{"demo":{"root":"missing"}}}""",
                """{"projects":{"demo":{"root":"../"}}}""",
            )

        for (invalid in invalidConfigs) {
            write(config, invalid)
            val result = call("validate", "packages", "--project", app.toString())
            assertEquals(4, result.code)
            assertEquals("incomplete", result.data.string("status"))
            assertTrue(result.data.toString().contains("discovery_incomplete"))
        }

        packageVersion(app, "cdk", "5.17.0")
        val result = call("validate", "packages", "--project", app.toString())
        assertEquals(4, result.code)
        assertTrue(result.data.toString().contains("TaigaPackageVersionMismatch"))
    }

    @Test
    fun `validation cannot report clean for oversized workspace manifests`() {
        val app = app("workspace", "5.18.0")
        write(app.resolve("angular.json"), """{"projects":{}}""".padEnd(1_048_577))

        val result = call("validate", "packages", "--project", app.toString())

        assertEquals(4, result.code)
        assertEquals("incomplete", result.data.string("status"))
        assertTrue(result.data.toString().contains("discovery_incomplete"))
    }

    @Test
    fun `validation reports interrupted discovery and preserves cancellation`() {
        val app = app("app", "5.18.0")
        try {
            Thread.currentThread().interrupt()
            val cancelled = call("validate", "packages", "--project", app.toString())
            assertEquals(4, cancelled.code)
            assertTrue(cancelled.data.toString().contains("cancelled"))
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    private fun snapshot(): Map<Path, Int> =
        Files.walk(root).use { paths ->
            paths.toList().associateWith { if (Files.isDirectory(it)) 0 else Files.readAllBytes(it).contentHashCode() }
        }

    private fun app(
        name: String,
        version: String,
    ): Path {
        val app = root.resolve(name)
        write(app.resolve("package.json"), """{"name":"$name","version":"1.0.0"}""")
        packageVersion(app, "core", version)
        return app
    }

    private fun packageVersion(
        app: Path,
        name: String,
        version: String,
    ) {
        write(
            app.resolve("node_modules/@taiga-ui/$name/package.json"),
            """{"name":"@taiga-ui/$name","version":"$version"}""",
        )
    }

    private fun write(
        path: Path,
        content: String,
    ) {
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
    }

    private fun call(vararg command: String): Result {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val flags =
            if (command.filterNot { it == "--offline" } == listOf("--version")) {
                listOf("--json")
            } else {
                listOf("--json", "--offline", "--cache-dir", cache.toString())
            }
        val code = runCli(flags + command, PrintStream(stdout), PrintStream(stderr), emptyMap())
        assertEquals("", stderr.toString(Charsets.UTF_8))
        return Result(code, Json.parseToJsonElement(stdout.toString(Charsets.UTF_8)).jsonObject)
    }

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

    private data class Result(
        val code: Int,
        val data: JsonObject,
    )
}
