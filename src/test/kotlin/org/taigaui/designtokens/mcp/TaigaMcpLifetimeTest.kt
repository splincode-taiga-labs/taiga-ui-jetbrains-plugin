package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.service
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture

class TaigaMcpLifetimeTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testClosingOneProjectCancelsOnlyItsInFlightCall() {
        getOrCreateProjectBaseDir()
        val secondPath = createTempDir("lifetime-checkout").toPath()
        Files.createDirectories(secondPath.resolve(".idea"))
        val second = PlatformTestUtil.loadAndOpenProject(secondPath, testRootDisposable)
        val firstSession = project.service<TaigaMcpSessionStatus>()
        val secondSession = second.service<TaigaMcpSessionStatus>()
        val firstStarted = CompletableFuture<Unit>()
        val secondStarted = CompletableFuture<Unit>()
        val secondCleaned = CompletableFuture<Unit>()
        val release = CompletableDeferred<String>()
        val first =
            submit {
                firstSession.whileOpen {
                    firstStarted.complete(Unit)
                    release.await()
                }
            }
        val other =
            submit {
                runCatching {
                    secondSession.whileOpen {
                        try {
                            secondStarted.complete(Unit)
                            awaitCancellation()
                        } finally {
                            secondCleaned.complete(Unit)
                        }
                    }
                }.exceptionOrNull()
            }

        try {
            PlatformTestUtil.waitForFuture(firstStarted)
            PlatformTestUtil.waitForFuture(secondStarted)
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
            assertTrue(second.isDisposed)
            assertTrue(PlatformTestUtil.waitForFuture(other) is CancellationException)
            assertTrue(secondCleaned.isDone)
            assertFalse(first.isDone)
            release.complete("survived")
            assertEquals("survived", PlatformTestUtil.waitForFuture(first))
        } finally {
            release.complete("cleanup")
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
            PlatformTestUtil.waitForFuture(first)
        }
    }

    fun testClientCancellationStopsProjectOwnedCall() {
        val session = project.service<TaigaMcpSessionStatus>()
        val request =
            submit {
                withTimeout(10_000) {
                    val started = CompletableDeferred<Unit>()
                    val cleaned = CompletableDeferred<Unit>()
                    val call =
                        launch {
                            session.whileOpen {
                                try {
                                    started.complete(Unit)
                                    awaitCancellation()
                                } finally {
                                    cleaned.complete(Unit)
                                }
                            }
                        }

                    started.await()
                    call.cancelAndJoin()
                    assertTrue(cleaned.isCompleted)
                    assertEquals("new call", session.whileOpen { "new call" })
                }
            }

        PlatformTestUtil.waitForFuture(request)
    }

    private fun <T> submit(action: suspend () -> T) =
        AppExecutorUtil.getAppExecutorService().submit(
            Callable { runBlocking { action() } },
        )
}
