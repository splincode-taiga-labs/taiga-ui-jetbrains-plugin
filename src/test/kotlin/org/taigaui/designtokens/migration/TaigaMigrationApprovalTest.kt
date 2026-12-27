package org.taigaui.designtokens.migration

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.components.service
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

class TaigaMigrationApprovalTest : HeavyPlatformTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testDeclinedMigrationDoesNotReprepareOrRunTheCli() {
        val root = workspace("process.exitCode = 7;")
        val plan = prepare(root)
        val result =
            runInBackground {
                project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                    plan,
                    prepare = { error("Declined migration must not be prepared again") },
                    output = MigrationOutput(),
                    confirmPlan = { false },
                )
            }

        assertEquals("cancelled", result.status)
        assertEquals("The user declined the migration.", result.message)
        assertFalse(Files.exists(root.resolve("migration-ran")))
    }

    fun testApprovedMigrationRunsTheLocalCliAndCapturesOutput() {
        val root =
            workspace(
                """
                const fs = require('node:fs');
                fs.writeFileSync('node_modules/@taiga-ui/cdk/package.json',
                    JSON.stringify({name: '@taiga-ui/cdk', version: '5.34.0'}));
                fs.writeFileSync('migration-ran', JSON.stringify(process.argv.slice(2)));
                console.log('Migration fixture completed');
                """.trimIndent(),
            )
        val plan = prepare(root)
        val result =
            runInBackground {
                project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                    plan,
                    prepare = { prepare(root) },
                    output = MigrationOutput(),
                    confirmPlan = { true },
                )
            }

        assertEquals("success", result.status)
        assertEquals(0, result.exitCode)
        assertTrue(result.output.contains("Migration fixture completed"))
        assertEquals("""["update","@taiga-ui/cdk@5"]""", Files.readString(root.resolve("migration-ran")))
    }

    fun testChangedRevisionAfterApprovalPreventsExecution() {
        val root = workspace("require('node:fs').writeFileSync('migration-ran', 'unexpected');")
        val plan = prepare(root)
        val failure =
            runInBackground {
                runCatching {
                    project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                        plan,
                        prepare = { prepare(root) },
                        output = MigrationOutput(),
                        confirmPlan = {
                            Files.writeString(root.resolve("package.json"), """{"name":"changed"}""")
                            true
                        },
                    )
                }.exceptionOrNull()
            }

        assertTrue(failure is IllegalStateException)
        assertEquals("The workspace or migration plan changed. Inspect the plan again.", failure?.message)
        assertFalse(Files.exists(root.resolve("migration-ran")))
    }

    fun testNativePreparationRejectsReplacedCliAfterApproval() {
        val root = workspace("process.exitCode = 7;")
        val plan = prepareMigration(root, root, existingPlan = false)
        val failure =
            runInBackground {
                runCatching {
                    project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                        plan,
                        prepare = { prepareMigration(root, root, existingPlan = false) },
                        output = MigrationOutput(),
                        confirmPlan = {
                            Files.writeString(
                                root.resolve("node_modules/@angular/cli/bin/ng.js"),
                                "require('node:fs').writeFileSync('migration-ran', 'unexpected');",
                            )
                            true
                        },
                    )
                }.exceptionOrNull()
            }

        assertEquals("The workspace or migration plan changed. Inspect the plan again.", failure?.message)
        assertFalse(Files.exists(root.resolve("migration-ran")))
    }

    fun testRevokedPermissionDuringConfirmationPreventsExecution() {
        val root = workspace("require('node:fs').writeFileSync('migration-ran', 'unexpected');")
        val plan = prepare(root)
        var allowed = true
        val failure =
            runInBackground {
                runCatching {
                    project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                        plan,
                        prepare = { error("A blocked migration must not be prepared again") },
                        output = MigrationOutput(),
                        checkPermission = { check(allowed) { "Permission revoked" } },
                        confirmPlan = {
                            allowed = false
                            true
                        },
                    )
                }.exceptionOrNull()
            }

        assertEquals("Permission revoked", failure?.message)
        assertFalse(Files.exists(root.resolve("migration-ran")))
    }

    fun testCommandFailurePreservesExitCodeAndReleasesMigrationLock() {
        val root = workspace("process.exitCode = 7;")
        val plan = prepare(root)
        val node = requireNotNull(PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("node"))
        val runner = project.service<TaigaMigrationRunner>()

        val failure =
            runInBackground {
                runner.runConfirmedPlan("revision") {
                    withContext(Dispatchers.IO) {
                        runMigrationCommand(node, plan.workspace, listOf("update")) { _, _ -> }
                    }
                    error("Expected the fixture command to fail")
                }
            }

        assertEquals("failed", failure.status)
        assertEquals("ng update failed (exit code 7).", failure.message)
        assertEquals(7, failure.exitCode)

        val retry = runInBackground { runner.runConfirmedPlan("revision") { error("Retry reached preparation") } }
        assertEquals("failed", retry.status)
        assertEquals("Retry reached preparation", retry.message)
    }

    fun testApprovedExistingNxPlanRunsOnlyTheSavedMigration() {
        val root = workspace("")
        val nx = Files.createDirectories(root.resolve("node_modules/nx/dist/bin"))
        Files.writeString(root.resolve("node_modules/nx/package.json"), """{"bin":{"nx":"./dist/bin/nx.js"}}""")
        Files.writeString(root.resolve("nx.json"), "{}")
        Files.writeString(
            nx.resolve("nx.js"),
            """
            const fs = require('node:fs');
            fs.writeFileSync('node_modules/@taiga-ui/cdk/package.json',
                JSON.stringify({name: '@taiga-ui/cdk', version: '5.34.0'}));
            fs.writeFileSync('migration-ran', JSON.stringify(process.argv.slice(2)));
            """.trimIndent(),
        )
        val saved = """{"migrations":[{"package":"@taiga-ui/cdk","name":"updateToV5","version":"5.0.0"}]}"""
        Files.writeString(root.resolve("migrations.json"), saved)
        val existing = prepareExistingNxMigration(root, root)
        val plan = PreparedMigration(existing.workspace, existing)
        plan.requireRevision(existing.revision)

        val result =
            runInBackground {
                project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                    plan,
                    prepare = {
                        val current = prepareExistingNxMigration(root, root)
                        PreparedMigration(current.workspace, current)
                    },
                    output = MigrationOutput(),
                    confirmPlan = { true },
                )
            }

        assertEquals("success", result.status)
        assertEquals(0, result.exitCode)
        val arguments = Files.readString(root.resolve("migration-ran"))
        assertEquals("""["migrate","--run-migrations=migrations.json"]""", arguments)
        assertEquals(saved, Files.readString(root.resolve("migrations.json")))
    }

    fun testPermissionRevokedAfterRepreparingPreventsCliExecution() {
        val root = workspace("require('node:fs').writeFileSync('migration-ran', 'unexpected');")
        val plan = prepare(root)
        var allowed = true
        val failure =
            runInBackground {
                runCatching {
                    project.service<TaigaMigrationRunner>().confirmAndRunPlan(
                        plan,
                        prepare = {
                            allowed = false
                            prepare(root)
                        },
                        output = MigrationOutput(),
                        checkPermission = { check(allowed) { "Permission revoked after preparation" } },
                        confirmPlan = { true },
                    )
                }.exceptionOrNull()
            }

        assertEquals("Permission revoked after preparation", failure?.message)
        assertFalse(Files.exists(root.resolve("migration-ran")))
    }

    private fun prepare(root: Path): PreparedMigration {
        val plan = prepareNewTaigaMigration(root, root)

        return PreparedMigration(plan.workspace, newRevision = plan.revision)
    }

    private fun workspace(script: String): Path {
        val projectRoot = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, projectRoot)
        val root = projectRoot.toNioPath().toRealPath()
        val cdk = Files.createDirectories(root.resolve("node_modules/@taiga-ui/cdk"))
        val cli = Files.createDirectories(root.resolve("node_modules/@angular/cli/bin"))
        Files.writeString(root.resolve("angular.json"), "{}")
        Files.writeString(root.resolve("package.json"), "{}")
        Files.writeString(cdk.resolve("package.json"), """{"name":"@taiga-ui/cdk","version":"4.110.0"}""")
        Files.writeString(cli.resolve("ng.js"), script)
        projectRoot.refresh(false, true)

        return root
    }

    private fun <T> runInBackground(action: suspend () -> T): T =
        PlatformTestUtil.waitForFuture(
            AppExecutorUtil.getAppExecutorService().submit(
                Callable { runBlocking { action() } },
            ),
        )
}
