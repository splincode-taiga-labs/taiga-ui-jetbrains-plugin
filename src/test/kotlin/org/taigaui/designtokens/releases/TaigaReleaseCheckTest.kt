package org.taigaui.designtokens.releases

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.Notification
import com.intellij.openapi.components.service
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.Callable
import kotlin.time.Duration

class TaigaReleaseCheckTest : HeavyPlatformTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testWorkspaceWithoutTaigaDoesNotRequestReleases() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        Files.writeString(root.toNioPath().resolve("package.json"), "{}")
        root.refresh(false, true)

        assertEquals(
            RELEASE_CHECK_INTERVAL,
            checkRelease(
                lookup = { error("Unexpected release lookup") },
                notify = { fail("Unexpected notification") },
            ),
        )
    }

    fun testInstalledMajorIsUsedAndMissingReleaseDoesNotNotify() {
        installTaiga()
        val majors = mutableListOf<Int>()

        assertEquals(
            RELEASE_RETRY_INTERVAL,
            checkRelease(
                lookup = { major ->
                    majors.add(major)
                    TaigaReleaseLookup(null, "unavailable")
                },
                notify = { fail("Unexpected notification") },
            ),
        )

        assertEquals(listOf(5), majors)
    }

    fun testStaleReleaseNeverTriggersANotification() {
        installTaiga()

        assertEquals(
            RELEASE_RETRY_INTERVAL,
            checkRelease(
                lookup = { TaigaReleaseLookup(requireNotNull(TaigaReleaseVersion.parse("5.35.0")), "stale") },
                notify = { fail("Stale release must not notify") },
            ),
        )
    }

    fun testWorkspaceUpdateIsDeliveredOnlyOnce() {
        installTaiga()
        val properties = PropertiesComponent.getInstance(project)
        val key = "org.taigaui.designtokens.lastNotifiedRelease.5"
        val previous = properties.getValue(key)
        val delivered = mutableListOf<Notification>()
        val available = requireNotNull(TaigaReleaseVersion.parse("5.35.0"))

        try {
            properties.unsetValue(key)
            repeat(2) {
                checkRelease(
                    lookup = { major ->
                        assertEquals(5, major)
                        TaigaReleaseLookup(available, "fresh")
                    },
                    notify = { delivered.add(it) },
                )
            }

            val notification = delivered.single()
            assertEquals("Taiga UI v5.35.0 is available", notification.title)
            assertTrue(notification.content.contains("v5.34.0"))
            assertEquals("v5.35.0", properties.getValue(key))
        } finally {
            delivered.forEach(Notification::expire)
            if (previous == null) properties.unsetValue(key) else properties.setValue(key, previous)
        }
    }

    private fun installTaiga() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val path = root.toNioPath()
        val core = Files.createDirectories(path.resolve("node_modules/@taiga-ui/core"))
        Files.writeString(path.resolve("package.json"), """{"dependencies":{"@taiga-ui/core":"5.34.0"}}""")
        Files.writeString(core.resolve("package.json"), """{"name":"@taiga-ui/core","version":"5.34.0"}""")
        root.refresh(false, true)
    }

    private fun checkRelease(
        lookup: suspend (Int) -> TaigaReleaseLookup,
        notify: (Notification) -> Unit,
    ): Duration {
        val future =
            AppExecutorUtil.getAppExecutorService().submit(
                Callable {
                    runBlocking { project.service<TaigaReleaseNotifications>().checkRelease(lookup, notify) }
                },
            )
        PlatformTestUtil.waitForFuture(future)
        return future.get()
    }
}
