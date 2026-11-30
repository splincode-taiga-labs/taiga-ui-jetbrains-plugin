package org.taigaui.designtokens.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.TaigaProjectDoctor
import org.taigaui.designtokens.diagnostics.toMarkdown
import org.taigaui.designtokens.documentation.TaigaDocsCacheStatus
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class CdnIconOfflineAcceptanceTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `proprietary catalog refreshes on expiry and survives offline restart`() {
        val workspace = temporaryFolder.newFolder().toPath()
        install(workspace, "core", "4.93.0")
        install(workspace, "proprietary", "4.93.0")
        val source = Files.writeString(workspace.resolve("app.ts"), "export {};")
        val disk = temporaryFolder.newFolder().toPath()
        var mode = TaigaNetworkMode.ONLINE
        var now = Instant.now().minusSeconds(3600)
        var fetches = 0
        val network = TaigaNetworkAccess { mode }
        val fetcher =
            IconCatalogFetcher {
                fetches++
                if (fetches == 1) catalog("old") else catalog("new")
            }
        val online = loader(network, fetcher, CdnIconCatalogCache(disk)) { now }
        val scope = requireNotNull(online.resolveScopeRoot(source))
        val first = online.loadCatalogWithPolicy(scope)
        assertEquals(listOf("@tui.fancy.medium.old"), first.catalog.names)
        assertEquals(1, fetches)
        val memory = IconCatalogCache(IconCatalogClock { now.toEpochMilli() })
        assertTrue(memory.publish(scope, memory.generation(scope), first))

        now = now.plusSeconds(899)
        assertTrue(requireNotNull(memory.lookup(scope)).isFresh)
        assertEquals(first.catalog.names, online.load(scope))
        assertEquals(1, fetches)

        now = now.plusSeconds(1)
        assertFalse(requireNotNull(memory.lookup(scope)).isFresh)
        val refreshed = online.loadCatalogWithPolicy(scope)
        assertEquals(listOf("@tui.fancy.medium.new"), refreshed.catalog.names)
        assertEquals(2, fetches)
        assertEquals(now.toEpochMilli() + 900_000, refreshed.expiresAtMillis)

        network.changeMode { mode = TaigaNetworkMode.OFFLINE_ONLY }
        now = now.plusSeconds(1800)
        val before = NetworkRequestDiagnostics.snapshot()
        val offline = loader(network, fetcher, CdnIconCatalogCache(disk)) { now }
        val offlineScope = requireNotNull(offline.resolveScopeRoot(source))
        assertEquals(refreshed.catalog.names, offline.load(offlineScope))
        assertEquals(2, fetches)
        assertEquals(before, NetworkRequestDiagnostics.snapshot())
        val snapshot = requireNotNull(CdnIconCatalogCache(disk).read())
        assertEquals(refreshed.catalog.names, snapshot.catalog.names)
    }

    @Test
    fun `doctor reports cache freshness without fetching and local icons take precedence`() {
        val workspace = temporaryFolder.newFolder().toPath()
        install(workspace, "core", "4.93.0")
        install(workspace, "proprietary", "4.93.0")
        val source = Files.writeString(workspace.resolve("app.ts"), "export {};")
        val disk = CdnIconCatalogCache(temporaryFolder.newFolder().toPath())
        val doctor = TaigaProjectDoctor(cdnIconCache = disk)
        val before = NetworkRequestDiagnostics.snapshot()
        val missing = doctor.inspectWithSources(source) { TaigaDocsCacheStatus.NOT_CACHED }
        assertEquals("unavailable", missing.sources?.cdnIconCache?.freshness)

        val fetchedAt = Instant.now().minusSeconds(3600)
        assertTrue(disk.write(catalog("cached"), fetchedAt) != null)
        val stale = doctor.inspectWithSources(source) { TaigaDocsCacheStatus.NOT_CACHED }
        assertEquals("stale", stale.sources?.cdnIconCache?.freshness)
        assertTrue(stale.toMarkdown().contains("CDN disk cache: stale (1 icons"))
        assertFalse(stale.toMarkdown().contains(workspace.toString()))

        assertTrue(disk.write(catalog("fresh"), Instant.now().minusSeconds(1)) != null)
        val fresh = doctor.inspectWithSources(source) { TaigaDocsCacheStatus.NOT_CACHED }
        assertEquals("fresh", fresh.sources?.cdnIconCache?.freshness)

        val localRoot = install(workspace, "tds-icons", "1.0.0")
        val icons = Files.createDirectories(localRoot.resolve("src"))
        Files.writeString(icons.resolve("local.svg"), "<svg/>")
        var fetches = 0
        val localLoader =
            loader(
                TaigaNetworkAccess { TaigaNetworkMode.ONLINE },
                IconCatalogFetcher {
                    fetches++
                    catalog("remote")
                },
                disk,
                Instant::now,
            )
        val scope = requireNotNull(localLoader.resolveScopeRoot(source))
        assertEquals(listOf("@tui.local"), localLoader.load(scope))
        assertEquals(0, fetches)
        val local = doctor.inspectWithSources(source) { TaigaDocsCacheStatus.NOT_CACHED }
        assertEquals("Local TDS icons", local.sources?.icons)
        assertNull(local.sources?.cdnIconCache)
        assertEquals(before, NetworkRequestDiagnostics.snapshot())
    }

    private fun loader(
        network: TaigaNetworkAccess,
        fetcher: IconCatalogFetcher,
        disk: CdnIconCatalogCache,
        now: () -> Instant,
    ): IconCatalogLoader =
        IconCatalogLoader(
            listOf(
                TdsIconCatalogSource(),
                CachedCdnIconCatalogSource(CdnIconCatalogRepository(network, fetcher, disk, now = now)),
                PublicIconCatalogSource(),
            ),
        )

    private fun install(
        workspace: Path,
        name: String,
        version: String,
    ): Path {
        val root = Files.createDirectories(workspace.resolve("node_modules/@taiga-ui/$name"))
        Files.writeString(root.resolve("package.json"), """{"name":"@taiga-ui/$name","version":"$version"}""")

        return root
    }

    private fun catalog(name: String): String = """{"icons":{"fancy/medium":["$name"]}}"""
}
