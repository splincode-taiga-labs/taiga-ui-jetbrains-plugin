package org.taigaui.designtokens.migration

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.util.Key
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

class TaigaMigrationCommandTest : BasePlatformTestCase() {
    fun testCommandUsesWorkspaceArgumentsAndEnvironment() {
        withScript(
            """
            console.log(JSON.stringify(process.argv.slice(2)));
            console.log(process.cwd());
            console.log('NO_COLOR=' + process.env.NO_COLOR);
            console.error('fixture stderr');
            """.trimIndent(),
        ) { plan ->
            val output = ConcurrentLinkedQueue<Pair<String, Key<*>>>()

            runBlocking {
                withContext(Dispatchers.IO) {
                    runMigrationCommand(node(), plan, listOf("update", "@taiga-ui/cdk@5")) { text, key ->
                        output.add(text to key)
                    }
                }
            }

            val stdout = output.filter { it.second == ProcessOutputTypes.STDOUT }.joinToString("") { it.first }
            val stderr = output.filter { it.second == ProcessOutputTypes.STDERR }.joinToString("") { it.first }
            assertTrue(stdout, stdout.contains("""["update","@taiga-ui/cdk@5"]"""))
            assertTrue(stdout, stdout.contains(plan.root.toString()))
            assertTrue(stdout, stdout.contains("NO_COLOR=1"))
            assertTrue(stderr, stderr.contains("fixture stderr"))
            val command = "> ng update @taiga-ui/cdk@5\n"
            assertTrue(output.any { it.first == command && it.second == ProcessOutputTypes.SYSTEM })
        }
    }

    fun testNonZeroExitCodeIsReportedAsFailure() {
        withScript("process.exitCode = 7;") { plan ->
            val failure =
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    runBlocking {
                        withContext(Dispatchers.IO) {
                            runMigrationCommand(node(), plan, listOf("update")) { _, _ -> }
                        }
                    }
                }

            assertEquals("ng update failed (exit code 7).", failure.message)
        }
    }

    fun testCancellingMigrationTerminatesTheRunningProcess() {
        withScript(
            """
            console.log(process.pid);
            setInterval(() => {}, 1000);
            """.trimIndent(),
        ) { plan ->
            runBlocking {
                val pid = CompletableDeferred<Long>()
                val process =
                    launch(Dispatchers.IO) {
                        runMigrationCommand(node(), plan, listOf("update")) { text, key ->
                            if (key == ProcessOutputTypes.STDOUT) {
                                text.trim().toLongOrNull()?.let { pid.complete(it) }
                            }
                        }
                    }

                try {
                    val handle = withTimeout(10_000) { ProcessHandle.of(pid.await()).orElseThrow() }
                    assertTrue(handle.isAlive)
                    process.cancelAndJoin()
                    assertFalse(handle.isAlive)
                } finally {
                    process.cancelAndJoin()
                }
            }
        }
    }

    fun testSuccessfulRootExitStopsPreviouslyObservedChild() {
        withScript(
            """
            const {spawn} = require('node:child_process');
            const child = spawn(process.execPath, ['-e',
                'const fs = require("node:fs"); const file = process.argv[1]; ' +
                'const timer = setInterval(() => fs.appendFileSync(file, "x"), 25); ' +
                'setTimeout(() => clearInterval(timer), 10000);',
                'heartbeat'], {stdio: 'ignore'});
            console.log(child.pid);
            child.unref();
            const fs = require('node:fs');
            const started = setInterval(() => {
                if (fs.existsSync('heartbeat')) {
                    clearInterval(started);
                    setTimeout(() => {}, 500);
                }
            }, 25);
            """.trimIndent(),
        ) { plan ->
            val heartbeat = plan.root.resolve("heartbeat")
            val child = AtomicReference<ProcessHandle>()
            try {
                runBlocking(Dispatchers.IO) {
                    runMigrationCommand(node(), plan, listOf("update"), 10_000) { text, key ->
                        if (key == ProcessOutputTypes.STDOUT) {
                            text.trim().toLongOrNull()?.let { ProcessHandle.of(it).ifPresent(child::set) }
                        }
                    }
                    assertTrue(Files.size(heartbeat) > 0)
                    // Give any final write in flight a chance to finish. A killed
                    // orphan can remain visible as a zombie until the OS reaps it.
                    delay(200)
                    val size = Files.size(heartbeat)
                    delay(300)
                    assertEquals("Migration child continued writing after its root exited", size, Files.size(heartbeat))
                }
            } finally {
                child.get()?.takeIf { it.isAlive }?.destroyForcibly()
            }
        }
    }

    fun testFailureAfterACompletedStepIsPartial() {
        val output = MigrationOutput()
        assertEquals("failed", output.failureStatus())
        output.commandCompleted()
        assertEquals("partial", output.failureStatus())
    }

    fun testMigrationDeadline() {
        withScript("setInterval(() => {}, 1000)") { plan ->
            val error =
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    runBlocking(Dispatchers.IO) {
                        runMigrationCommand(node(), plan, listOf("update"), 250) { _, _ -> }
                    }
                }
            assertTrue(error.message.orEmpty().contains("timed out"))
        }
    }

    fun testNxGuardDoesNotRejectUnrelatedNodeHelpers() {
        withScript(
            """
            const {spawnSync} = require("node:child_process");
            const code = 'console.log(process.env.TAIGA_MIGRATION_CHAIN)';
            const expected = process.env.TAIGA_MIGRATION_CHAIN + '\n';
            for (const [args, input] of [
                [['-e', code, 'nonexistent-positional-argument'], undefined],
                [['--eval=' + code, process.argv[1], ...process.argv.slice(2)], undefined],
                [['-p', 'process.env.TAIGA_MIGRATION_CHAIN', 'nonexistent-positional-argument'], undefined],
                [['-', 'nonexistent-positional-argument'], code],
            ]) {
                const child = spawnSync(process.execPath, args, {encoding: 'utf8', input});
                if (child.status !== 0 || child.stdout.replace(/\r\n/g, '\n') !== expected) {
                    console.error(child.stderr);
                    process.exit(9);
                }
            }
            """.trimIndent(),
        ) { original ->
            val plan = original.copy(cli = TaigaMigrationCli.NX)
            runBlocking(Dispatchers.IO) {
                runMigrationCommand(node(), plan, listOf("migrate"), 10_000) { _, _ -> }
            }
        }
    }

    fun testRecursiveNxEntryIsStoppedBeforeSecondExecution() {
        withScript(
            """
            if (process.env.ALREADY_STARTED) process.exit(9);
            process.env.ALREADY_STARTED = "1";
            const child = require("node:child_process").spawnSync(process.execPath, process.argv.slice(1));
            process.exit(child.status ?? 8);
            """.trimIndent(),
        ) { original ->
            val plan = original.copy(cli = TaigaMigrationCli.NX)
            val error =
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    runBlocking(Dispatchers.IO) {
                        runMigrationCommand(node(), plan, listOf("migrate"), 10_000) { _, _ -> }
                    }
                }
            assertEquals("nx migrate failed (exit code 70).", error.message)
        }
    }

    private fun node() =
        requireNotNull(PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("node")) {
            "Node.js is required for the migration command tests."
        }

    private fun withScript(
        source: String,
        action: (TaigaMigrationPlan) -> Unit,
    ) {
        val root = Files.createTempDirectory("taiga migration command").toRealPath()
        val plan =
            TaigaMigrationPlan(root, TaigaMigrationCli.ANGULAR, root.resolve("node_modules/@angular/cli/bin/ng.js"))

        try {
            writeScript(plan.script, source)
            action(plan)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun writeScript(
        script: Path,
        source: String,
    ) {
        Files.createDirectories(script.parent)
        Files.writeString(script, source)
    }
}
