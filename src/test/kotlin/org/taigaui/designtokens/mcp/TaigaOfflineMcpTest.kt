package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.taigaui.designtokens.cli.runCli
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.benchmarkValidation
import org.taigaui.designtokens.documentation.TaigaDocsCache
import org.taigaui.designtokens.documentation.TaigaDocsService
import org.taigaui.designtokens.documentation.TaigaDocsSources
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.settings.TaigaNetworkMode
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class TaigaOfflineMcpTest : TaigaMcpTestCase() {
    fun testBenchmarkDoctorApp() =
        withOfflineBundles {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            val app = root.toNioPath().resolve("app")
            val version = "5.18.0"
            writeApp(app, version, "eye")
            Files.writeString(app.resolve("project.json"), """{"projectType":"application"}""")
            val template = """<button (click.stop.stop)="save()">Save</button>"""
            val expected = (1..12).map { "view-$it.html" }
            for (name in expected) {
                Files.writeString(app.resolve(name), template)
                Files.writeString(app.resolve(name.replace(".html", ".ts")), "export const active = true;")
            }
            root.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val inspect = tool("taiga_ui_inspect_app")
            val request = buildJsonObject { put("source", "app") }
            benchmarkValidation(
                scenario = "doctor",
                release = version,
                files = 24,
                findings = expected.size,
                measure = { inspect.callInProject(request) },
            ) { result ->
                val report = result.successData()
                assertEquals("app", report["application"]?.jsonPrimitive?.content)
                assertEquals("false", report["partial"]?.jsonPrimitive?.content)
                assertEquals("24", report["inspectedFiles"]?.jsonPrimitive?.content)
                val findings = requireNotNull(report["findings"]).jsonArray.map { it.jsonObject }
                assertTrue(findings.all { it["inspection"]?.jsonPrimitive?.content == "DuplicateTaigaUIEventModifier" })
                val paths = findings.map { it.getValue("file").jsonPrimitive.content }
                assertEquals(expected.map { "app/$it" }.sorted(), paths.sorted())
            }
            expected.forEach { assertEquals(template, Files.readString(app.resolve(it))) }
        }

    fun testOfflineApiSearchUsesMatchingBundleOnColdAndWarmStarts() =
        withOfflineBundles {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            writeApp(root.toNioPath().resolve("legacy"), "4.110.0", "legacy")
            writeApp(root.toNioPath().resolve("modern"), "5.34.1", "modern")
            for ((app, version) in listOf("legacy" to "4.110.0", "modern" to "5.34.1")) {
                val appPath = root.toNioPath().resolve(app)
                Files.writeString(appPath.resolve("app.ts"), "export {};")
                Files.writeString(
                    appPath.resolve("package.json"),
                    """{"name":"$app","dependencies":{"@taiga-ui/core":"$version"}}""",
                )
                Files.writeString(
                    appPath.resolve("tsconfig.json"),
                    """{"compilerOptions":{"module":"ESNext","moduleResolution":"bundler"}}""",
                )
            }
            Files.writeString(
                root.toNioPath().resolve("modern/node_modules/@taiga-ui/core/package.json"),
                """{"name":"@taiga-ui/core","version":"5.34.1","types":"./index.d.ts"}""",
            )
            Files.writeString(
                root.toNioPath().resolve("modern/node_modules/@taiga-ui/core/index.d.ts"),
                "export declare class TuiButton {}\nexport declare class TuiLink {}",
            )
            root.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val search = tool("taiga_ui_search_api")

            repeat(2) {
                for ((app, version) in listOf("legacy" to "4.110.0", "modern" to "5.34.1")) {
                    val result =
                        search
                            .callInProject(
                                buildJsonObject {
                                    put("source", app)
                                    put("query", "tuiButton")
                                },
                            ).successData()
                    val provenance = result["documentation"]?.jsonObject

                    assertEquals(version, result["installedVersion"]?.jsonPrimitive?.content)
                    assertEquals(version.substringBefore('.'), provenance?.get("major")?.jsonPrimitive?.content)
                    assertEquals("BUNDLED", provenance?.get("origin")?.jsonPrimitive?.content)
                    assertTrue(result["matches"]?.jsonArray?.isNotEmpty() == true)
                    assertOfflineExamplesAndContext(app, version)
                }
            }

            assertCliContract(root.toNioPath(), "legacy")
            assertCliContract(root.toNioPath(), "modern")

            val compact =
                search
                    .callInProject(
                        buildJsonObject {
                            put("source", "modern")
                            put("query", "tuiButton")
                            put("limit", 1)
                            put("compact", true)
                        },
                    ).successData()
            val entry =
                compact
                    .getValue("matches")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("components/button", entry["sectionId"]?.jsonPrimitive?.content)
            assertFalse(entry.keys.any { it in setOf("symbols", "selectors", "summary") })

            val directoryExample =
                tool("taiga_ui_get_examples")
                    .callInProject(
                        buildJsonObject {
                            put("source", "modern")
                            put("names", listOf("components/button").jsonStrings())
                        },
                    ).successData()
            val button = requireNotNull(directoryExample["results"]).jsonArray.single().jsonObject
            assertEquals("source_file_required", button.verificationStatus())
            assertTrue(requireNotNull(button["verifiedExports"]).jsonArray.isEmpty())

            val doctor = tool("taiga_ui_inspect_project").callInProject(buildJsonObject { put("source", "legacy") })
            assertEquals("OFFLINE_ONLY", doctor.successData()["networkPolicy"]?.jsonPrimitive?.content)
            val guide =
                tool("taiga_ui_get_migration_guide")
                    .callInProject(buildJsonObject { put("source", "legacy/app.ts") })
                    .successData()
            assertEquals("4.110.0", guide["installedVersion"]?.jsonPrimitive?.content)
            assertEquals(
                "5",
                guide["documentation"]
                    ?.jsonObject
                    ?.get("major")
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals(
                "BUNDLED",
                guide["documentation"]
                    ?.jsonObject
                    ?.get("origin")
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals("available", guide["status"]?.jsonPrimitive?.content)
            assertTrue(requireNotNull(guide["markdown"]).jsonPrimitive.content.contains("Troubleshooting"))
        }

    fun testExamplesAndDoctorWithUnavailableIndexes() =
        withOfflineBundles {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            val app = root.toNioPath().resolve("app")
            writeApp(app, "5.34.1", "search")
            Files.writeString(
                app.resolve("package.json"),
                """{"name":"app","dependencies":{"@taiga-ui/core":"5.34.1"}}""",
            )
            Files.writeString(app.resolve("project.json"), """{"projectType":"application"}""")
            Files.writeString(app.resolve("app.ts"), "export {};")
            Files.writeString(
                app.resolve("tsconfig.json"),
                """{"compilerOptions":{"module":"ESNext","moduleResolution":"bundler"}}""",
            )
            Files.writeString(
                app.resolve("node_modules/@taiga-ui/core/package.json"),
                """{"name":"@taiga-ui/core","version":"5.34.1","types":"./index.d.ts"}""",
            )
            Files.writeString(
                app.resolve("node_modules/@taiga-ui/core/index.d.ts"),
                "export declare class TuiButton {}",
            )
            root.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(project)

            val examples = tool("taiga_ui_get_examples")
            val inspect = tool("taiga_ui_inspect_app")
            val arguments =
                buildJsonObject {
                    put("source", "app/app.ts")
                    put("names", listOf("components/button").jsonStrings())
                }
            DumbModeTestUtils.runInDumbModeSynchronously(project) {
                assertIndexIndependentTools()
                val response = examples.callInProject(arguments).successData()
                val button =
                    response
                        .getValue("results")
                        .jsonArray
                        .single()
                        .jsonObject
                assertEquals("available", button["status"]?.jsonPrimitive?.content)
                val example =
                    button
                        .getValue("example")
                        .jsonPrimitive
                        .content
                assertTrue(example.contains("tuiButton"))
                assertTrue(button.getValue("verifiedExports").jsonArray.isEmpty())
                assertEquals("unconfirmed", button.verificationStatus())
                val reason =
                    button
                        .getValue("exportVerification")
                        .jsonObject
                        .getValue("reason")
                        .jsonPrimitive
                        .content
                assertTrue(reason.contains("indexes are not available"))

                for (mode in listOf("app", "migration", "upgrade")) {
                    val result =
                        inspect.callInProject(
                            buildJsonObject {
                                put("source", "app")
                                put("mode", mode)
                                if (mode == "upgrade") put("targetVersion", "5.36.0")
                            },
                        )
                    assertTrue(result.isError)
                    assertTrue(result.toString().contains("Project indexes are not available"))
                }
            }

            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val response = examples.callInProject(arguments).successData()
            val button =
                response
                    .getValue("results")
                    .jsonArray
                    .single()
                    .jsonObject
            assertVerifiedCoreExport(button, "TuiButton")
            val report = inspect.callInProject(buildJsonObject { put("source", "app") }).successData()
            assertEquals("app", report["application"]?.jsonPrimitive?.content)
        }

    private fun assertIndexIndependentTools() {
        val source = buildJsonObject { put("source", "app") }
        val projectReport = tool("taiga_ui_inspect_project").callInProject(source).successData()
        assertEquals("5.34.1", projectReport["version"]?.jsonPrimitive?.content)

        val api =
            tool("taiga_ui_search_api")
                .callInProject(
                    buildJsonObject {
                        put("source", "app")
                        put("query", "tuiButton")
                    },
                ).successData()
        assertEquals("5.34.1", api["installedVersion"]?.jsonPrimitive?.content)
        assertTrue(api.getValue("matches").jsonArray.isNotEmpty())

        val icons =
            tool("taiga_ui_search_icons")
                .callInProject(
                    buildJsonObject {
                        put("source", "app")
                        put("query", "search")
                    },
                ).successData()
        val icon =
            icons
                .getValue("matches")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("@tui.search", icon["name"]?.jsonPrimitive?.content)

        val templates =
            tool("taiga_ui_inspect_app")
                .callInProject(
                    buildJsonObject {
                        put("source", "app")
                        put("mode", "templates")
                    },
                ).successData()
        assertEquals("1", templates["schemaVersion"]?.jsonPrimitive?.content)
        // The synthetic app has no Angular component templates. No false clean report is allowed.
        assertEquals("incomplete", templates["status"]?.jsonPrimitive?.content)
        assertEquals("true", templates["partial"]?.jsonPrimitive?.content)
        assertTrue(templates.getValue("skipped").jsonArray.isNotEmpty())
    }

    private fun assertCliContract(
        root: Path,
        app: String,
    ) {
        val section = "components/button"
        val prefix =
            listOf(
                "--offline",
                "--json",
                "--project",
                root.resolve(app).toString(),
                "--cache-dir",
                root.resolve("contract-cache").toString(),
            )
        val search =
            buildJsonObject {
                put("source", app)
                put("query", "tuiButton")
            }
        val api =
            buildJsonObject {
                put("source", app)
                put("sectionId", section)
            }
        val examples =
            buildJsonObject {
                put("source", app)
                put("names", listOf(section).jsonStrings())
            }
        val source = buildJsonObject { put("source", app) }
        val cases =
            listOf(
                Triple("taiga_ui_search_api", search, listOf("search", "tuiButton")),
                Triple("taiga_ui_read_api", api, listOf("api", section)),
                Triple("taiga_ui_get_examples", examples, listOf("examples", section)),
                Triple("taiga_ui_get_generation_context", source, listOf("context")),
            )
        for ((name, args, command) in cases) {
            val stdout = ByteArrayOutputStream()
            assertEquals(0, runCli(prefix + command, PrintStream(stdout), System.err, emptyMap()))
            val cli = Json.parseToJsonElement(stdout.toString(Charsets.UTF_8)).jsonObject
            val mcp = tool(name).callInProject(args).successData()
            if (name == "taiga_ui_get_examples") {
                val result =
                    mcp
                        .getValue("results")
                        .jsonArray
                        .single()
                        .jsonObject
                val shared = JsonObject(result - setOf("verifiedExports", "exportVerification"))
                assertEquals(cli.getValue("results").jsonArray.single(), shared)
                assertEquals(cli - "results", mcp - "results")
            } else {
                assertEquals(cli, mcp)
            }
        }
    }

    fun testOfflineGenerationResolvesExportsFromBothInstalledTaigaVersions() {
        val fixtures = Path.of("test-fixtures").toAbsolutePath().normalize()
        val apps = listOf("taiga-ui-v4" to "4.93.0", "taiga-ui-v5" to "5.18.0")
        assumeTrue(
            "Run npm run install:fixtures --prefix test-fixtures to verify the installed Taiga UI APIs.",
            apps.all { (app, _) ->
                Files.isRegularFile(fixtures.resolve("$app/node_modules/@taiga-ui/core/package.json"))
            },
        )
        VfsRootAccess.allowRootAccess(testRootDisposable, fixtures.toString())

        withOfflineBundles {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            for ((app, _) in apps) {
                val appPath = Files.createDirectories(root.toNioPath().resolve(app))
                val fixture = fixtures.resolve(app)
                Files.copy(fixture.resolve("package.json"), appPath.resolve("package.json"))
                Files.createSymbolicLink(appPath.resolve("node_modules"), fixture.resolve("node_modules"))
                Files.copy(fixture.resolve("mcp-smoke.ts"), appPath.resolve("mcp-smoke.ts"))
                Files.writeString(appPath.resolve("barrel.ts"), "export {TuiButton} from '@taiga-ui/core';")
                Files.writeString(
                    appPath.resolve("app.ts"),
                    "import * as ui from './barrel'; export const button = ui.TuiButton;",
                )
                Files.writeString(
                    appPath.resolve("tsconfig.json"),
                    """{"compilerOptions":{"module":"ESNext","moduleResolution":"bundler"}}""",
                )
            }
            root.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(project)

            repeat(2) {
                for ((app, version) in apps) {
                    assertOfflineGeneration("$app/mcp-smoke.ts", version)
                    assertOfflineGeneration("$app/app.ts", version)
                }
            }
        }
    }

    private fun assertOfflineGeneration(
        source: String,
        version: String,
    ) {
        val context =
            tool("taiga_ui_get_generation_context")
                .callInProject(buildJsonObject { put("source", source) })
                .successData()
        assertEquals(version, context["installedVersion"]?.jsonPrimitive?.content)
        val brief =
            tool("taiga_ui_get_generation_context")
                .callInProject(
                    buildJsonObject {
                        put("source", source)
                        put("compact", true)
                    },
                ).successData()
        assertEquals(context - setOf("checklist", "commonMistakes"), brief - "guidanceOmitted")
        val documentation = requireNotNull(context["documentation"]).jsonObject
        assertEquals("BUNDLED", documentation["origin"]?.jsonPrimitive?.content)
        assertEquals(version.substringBefore('.'), documentation["major"]?.jsonPrimitive?.content)
        val api =
            tool("taiga_ui_get_examples")
                .callInProject(
                    buildJsonObject {
                        put("source", source)
                        put("names", listOf("components/button", "components/button-x").jsonStrings())
                    },
                ).successData()
        assertEquals(version, api["installedVersion"]?.jsonPrimitive?.content)
        assertEquals(documentation, api["documentation"])
        val (button, buttonX) = requireNotNull(api["results"]).jsonArray.map { it.jsonObject }
        assertVerifiedCoreExport(button, "TuiButton")
        val compact =
            tool("taiga_ui_get_examples")
                .callInProject(
                    buildJsonObject {
                        put("source", source)
                        put("names", listOf("components/button", "components/button").jsonStrings())
                        put("compact", true)
                    },
                ).successData()
        val (first, repeated) = compact.getValue("results").jsonArray.map { it.jsonObject }
        assertVerifiedCoreExport(first, "TuiButton")
        assertEquals(button["exportVerification"], first["exportVerification"])
        assertEquals(button["example"], first["example"])
        assertEquals(first["sectionId"], repeated["sectionId"])
        assertEquals("reference", repeated.getValue("status").jsonPrimitive.content)
        assertFalse("example" in repeated)
        assertTrue(first.toString().length + repeated.toString().length < 2 * button.toString().length)
        if (version.startsWith("5.")) {
            assertVerifiedCoreExport(buttonX, "TuiButtonX")
            assertTrue(requireNotNull(buttonX["example"]).jsonPrimitive.content.contains("tuiButtonX"))
        } else {
            assertEquals("not_found", buttonX["status"]?.jsonPrimitive?.content)
        }
    }

    private fun assertVerifiedCoreExport(
        result: JsonObject,
        symbol: String,
    ) {
        val expected =
            buildJsonObject {
                put("symbol", symbol)
                put("package", "@taiga-ui/core")
            }
        assertTrue(result.toString(), expected in requireNotNull(result["verifiedExports"]).jsonArray)
    }

    private fun withOfflineBundles(action: () -> Unit) {
        val docs = project.service<TaigaDocsService>()
        val settings = service<TaigaDesignTokensSettings>()
        val previousMode = settings.networkMode
        val cache = TaigaDocsCache(taigaIdeCacheRoot().resolve("documentation"))
        val sources = listOf(4, 5).map { major -> requireNotNull(TaigaDocsSources.forMajor(major)) }
        val originals = sources.associateWith(cache::read)

        try {
            settings.networkMode = TaigaNetworkMode.OFFLINE_ONLY
            docs.clearMemory()
            sources.forEach(cache::invalidate)
            val before = NetworkRequestDiagnostics.snapshot()
            action()
            assertEquals(before, NetworkRequestDiagnostics.snapshot())
        } finally {
            settings.networkMode = previousMode
            docs.clearMemory()
            originals.forEach { (source, original) ->
                if (original != null) {
                    cache.write(source, original)
                }
            }
        }
    }

    private fun assertOfflineExamplesAndContext(
        app: String,
        version: String,
    ) {
        val source = "$app/app.ts"
        val context =
            tool("taiga_ui_get_generation_context")
                .callInProject(buildJsonObject { put("source", source) })
                .successData()
        assertEquals(version, context["installedVersion"]?.jsonPrimitive?.content)
        assertTrue(JsonPrimitive("@taiga-ui/core") in requireNotNull(context["installedPackages"]).jsonArray)
        assertTrue(requireNotNull(context["checklist"]).jsonPrimitive.content.contains("import", ignoreCase = true))
        assertTrue(requireNotNull(context["commonMistakes"]).jsonPrimitive.content.contains("Wrong Import"))

        val examples =
            tool("taiga_ui_get_examples")
                .callInProject(
                    buildJsonObject {
                        put("source", source)
                        put("names", listOf("components/button", "tuiLink", "buttn", "zzzzzz").jsonStrings())
                    },
                ).successData()
        assertEquals(version, examples["installedVersion"]?.jsonPrimitive?.content)
        assertEquals(
            version.substringBefore('.'),
            examples["documentation"]
                ?.jsonObject
                ?.get("major")
                ?.jsonPrimitive
                ?.content,
        )
        assertEquals("2", examples["matched"]?.jsonPrimitive?.content)
        val results = requireNotNull(examples["results"]).jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("available", "available", "choose_section", "not_found"),
            results.map { it["status"]?.jsonPrimitive?.content },
        )
        val (button, link) = results
        assertEquals("components/button", button["sectionId"]?.jsonPrimitive?.content)
        assertEquals("components/link", link["sectionId"]?.jsonPrimitive?.content)
        assertTrue(requireNotNull(button["example"]).jsonPrimitive.content.contains("tuiButton"))
        val exports = requireNotNull(button["verifiedExports"]).jsonArray
        val unconfirmed = requireNotNull(button["exportVerification"]?.jsonObject?.get("unconfirmedSymbols")).jsonArray
        if (app == "modern") {
            val verified = exports.single().jsonObject
            assertEquals("TuiButton", verified["symbol"]?.jsonPrimitive?.content)
            assertEquals("@taiga-ui/core", verified["package"]?.jsonPrimitive?.content)
            assertEquals("partial", button.verificationStatus())
            assertEquals(listOf(JsonPrimitive("TuiButtonOptions")), unconfirmed)
            assertEquals("verified", link.verificationStatus())
        } else {
            assertTrue(exports.isEmpty())
            assertEquals("unconfirmed", button.verificationStatus())
            val verification = button.getValue("exportVerification").jsonObject
            val reason = verification.getValue("reason").jsonPrimitive.content
            assertTrue(reason.contains("public exports"))
            assertEquals(listOf(JsonPrimitive("TuiButton"), JsonPrimitive("TuiButtonOptions")), unconfirmed)
        }
    }

    fun testUpgradePreviewIsOfflineBoundedAndIsolated() =
        withOfflineBundles {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            val marker = "/* TODO: (Taiga UI migration) */"
            for (name in listOf("app", "libs/shared", "app/nested")) {
                val path = root.toNioPath().resolve(name)
                writeApp(path, if (name == "app/nested") "5.36.0" else "4.112.0", "test")
                Files.writeString(path.resolve("project.json"), "{}")
                Files.writeString(path.resolve("styles.css"), marker)
                Files.writeString(path.resolve("clean.ts"), "export const text = '@taiga-ui/legacy';")
                Files.writeString(path.resolve("old.ts"), "import {TuiSelectModule} from '@taiga-ui/legacy';")
            }
            root.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val inspect = tool("taiga_ui_inspect_app")

            fun request(
                source: String,
                version: String = "5.36.0",
                limit: Int = 20,
            ) = buildJsonObject {
                put("source", source)
                put("mode", "upgrade")
                put("targetVersion", version)
                put("limit", limit)
            }
            for (name in listOf("app", "libs/shared")) {
                val report = inspect.callInProject(request(name)).successData()
                assertEquals(name, report["application"]?.jsonPrimitive?.content)
                assertEquals("4.112.0", report["installedVersion"]?.jsonPrimitive?.content)
                assertEquals("unknown", report["targetSelectMetadata"]?.jsonPrimitive?.content)
                assertEquals("true", report["partial"]?.jsonPrimitive?.content)
                val findings = requireNotNull(report["findings"]).jsonArray.map { it.jsonObject }
                val files = findings.map { requireNotNull(it["file"]).jsonPrimitive.content }.toSet()
                assertEquals(setOf("$name/old.ts", "$name/styles.css"), files)
                assertTrue(findings.all { it["confidence"]?.jsonPrimitive?.content == "manual_review" })
                assertEquals(marker, Files.readString(root.toNioPath().resolve("$name/styles.css")))
            }
            val limited = inspect.callInProject(request("app", limit = 1)).successData()
            assertEquals("true", limited["scanTruncated"]?.jsonPrimitive?.content)
            assertEquals(1, limited["findings"]?.jsonArray?.size)
            assertTrue(inspect.callInProject(request("app/nested")).isError)
            for (version in listOf("", "latest", "4.112.0", "5.36.0-rc.1")) {
                assertTrue(inspect.callInProject(request("app", version)).isError)
            }
        }

    fun testMigrationDiagnosticsUseOnlyTheSelectedApp() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val legacy = root.toNioPath().resolve("legacy")
        val modern = root.toNioPath().resolve("modern")
        writeApp(legacy, "4.110.0", "legacy")
        writeApp(modern, "5.34.1", "modern")
        for (app in listOf(legacy, modern)) {
            Files.writeString(app.resolve("project.json"), "{}")
            Files.writeString(app.resolve("styles.css"), "/* TODO: (Taiga UI migration) */")
        }
        root.refresh(false, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        val report =
            tool("taiga_ui_inspect_app")
                .callInProject(
                    buildJsonObject {
                        put("source", "modern/styles.css")
                        put("mode", "migration")
                    },
                ).successData()

        assertEquals("modern", report["application"]?.jsonPrimitive?.content)
        assertEquals("false", report["partial"]?.jsonPrimitive?.content)
        val finding = requireNotNull(report["findings"]?.jsonArray).single().jsonObject
        assertEquals("modern/styles.css", finding["file"]?.jsonPrimitive?.content)
        assertEquals("TaigaV5MigrationTodo", finding["inspection"]?.jsonPrimitive?.content)
        assertEquals("1", finding["line"]?.jsonPrimitive?.content)
    }
}

private fun JsonObject.verificationStatus(): String? =
    this["exportVerification"]
        ?.jsonObject
        ?.get("status")
        ?.jsonPrimitive
        ?.content
