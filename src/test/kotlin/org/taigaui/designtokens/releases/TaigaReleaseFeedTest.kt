package org.taigaui.designtokens.releases

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class TaigaReleaseFeedTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun selectsTheLatestStableGitHubReleaseOfEachMajor() {
        val json =
            """
            [
                {"tag_name":"v5.9.0","draft":false,"prerelease":false},
                {"tag_name":"v4.110.0","draft":false,"prerelease":false},
                {"tag_name":"v5.34.1","draft":false,"prerelease":false},
                {"tag_name":"v5.35.0","draft":true,"prerelease":false},
                {"tag_name":"v5.36.0","draft":false,"prerelease":true},
                {"tag_name":"v5.37.0-canary.1","draft":false,"prerelease":false},
                {"tag_name":"not-a-version","draft":false,"prerelease":false},
                {"tag_name":"v5.39.0"},
                null
            ]
            """.trimIndent()

        assertEquals(mapOf(4 to version("v4.110.0"), 5 to version("v5.34.1")), parseTaigaReleases(json))
        assertTrue(parseTaigaReleases("""{"message":"Unavailable"}""").isEmpty())
    }

    @Test
    fun onlyNotifiesForVersionsNewerThanTheInstallationAndPreviousAnnouncement() {
        val installed = version("5.9.0+build")

        assertTrue(shouldShowRelease(installed, version("v5.34.1"), null))
        assertTrue(shouldShowRelease(installed, version("v5.34.1"), version("v5.34.0")))
        assertFalse(shouldShowRelease(installed, version("v5.34.1"), version("v5.34.1")))
        assertFalse(shouldShowRelease(installed, version("v5.34.1"), version("v5.35.0")))
        assertFalse(shouldShowRelease(installed, version("v5.9.0"), null))
        assertFalse(shouldShowRelease(installed, version("v5.8.9"), null))
        assertFalse(shouldShowRelease(installed, version("v6.0.0"), null))
        assertFalse(shouldShowRelease(installed, version("v5.34.1-canary.1"), null))
    }

    @Test
    fun notifiesAboutTheStableVersionOfAnInstalledPrerelease() {
        assertTrue(shouldShowRelease(version("5.34.1-rc.0"), version("v5.34.1"), null))
        assertFalse(shouldShowRelease(version("5.35.0-rc.0"), version("v5.34.1"), null))
    }

    @Test
    fun ignoresNonCanonicalTagsAndInvalidReleaseMetadata() {
        val json =
            """
            [
                {"tag_name":"5.40.0","draft":false,"prerelease":false},
                {"tag_name":"v5.40.0+build","draft":false,"prerelease":false},
                {"tag_name":"v5.40.0","draft":"false","prerelease":false},
                {"tag_name":"v5.40.0","draft":false,"prerelease":0},
                {"tag_name":null,"draft":false,"prerelease":false},
                {"tag_name":{},"draft":false,"prerelease":false},
                {"draft":false,"prerelease":false},
                {"tag_name":"v999999999999.0.0","draft":false,"prerelease":false},
                {"tag_name":"v5.34.1","draft":false,"prerelease":false},
                {"tag_name":"v5.33.0","draft":false,"prerelease":false}
            ]
            """.trimIndent()

        assertEquals(mapOf(5 to version("5.34.1")), parseTaigaReleases(json))
        assertEquals("https://github.com/taiga-family/taiga-ui/releases/tag/v5.34.1", version("5.34.1").url)
    }

    @Test
    fun cachesStableReleasesAcrossMajorVersionsUntilTheRefreshInterval() =
        runBlocking {
            val feed = TaigaReleaseFeed()
            val clock = TestTimeSource()
            var requests = 0
            val fetch = {
                requests++
                mapOf(4 to version("4.110.0"), 5 to version("5.34.$requests"))
            }

            assertEquals(version("5.34.1"), feed.latestFor(5, fetch, clock))
            assertEquals(version("4.110.0"), feed.latestFor(4, fetch, clock))
            assertNull(feed.latestFor(6, fetch, clock))
            clock += RELEASE_CHECK_INTERVAL - 1.seconds
            assertEquals(version("5.34.1"), feed.latestFor(5, fetch, clock))
            assertEquals(1, requests)

            clock += 1.seconds
            assertEquals(version("5.34.2"), feed.latestFor(5, fetch, clock))
            assertEquals(2, requests)
        }

    @Test
    fun retriesAnEmptyReleaseFeedAfterFifteenMinutes() =
        runBlocking {
            val feed = TaigaReleaseFeed()
            val clock = TestTimeSource()
            var requests = 0
            val fetch = {
                requests++
                if (requests == 1) emptyMap() else mapOf(5 to version("5.34.1"))
            }

            assertNull(feed.latestFor(5, fetch, clock))
            clock += 15.minutes - 1.seconds
            assertNull(feed.latestFor(5, fetch, clock))
            assertEquals(1, requests)

            clock += 1.seconds
            assertEquals(version("5.34.1"), feed.latestFor(5, fetch, clock))
            clock += 15.minutes
            assertEquals(version("5.34.1"), feed.latestFor(5, fetch, clock))
            assertEquals(2, requests)
        }

    @Test
    fun offlineLookupNeverFetchesAndReportsExpiredCachedVersions() =
        runBlocking {
            var mode = TaigaNetworkMode.OFFLINE_ONLY
            val network = TaigaNetworkAccess { mode }
            val feed = TaigaReleaseFeed()
            val clock = TestTimeSource()
            var requests = 0
            val fetch = {
                requests++
                mapOf(5 to version("5.34.$requests"))
            }

            assertEquals(
                TaigaReleaseLookup(null, "unavailable"),
                feed.lookup(5, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )
            assertEquals(0, requests)

            network.changeMode { mode = TaigaNetworkMode.ONLINE }
            assertEquals(
                TaigaReleaseLookup(version("5.34.1"), "fresh"),
                feed.lookup(5, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )

            network.changeMode { mode = TaigaNetworkMode.OFFLINE_ONLY }
            clock += RELEASE_CHECK_INTERVAL
            assertEquals(
                TaigaReleaseLookup(version("5.34.1"), "stale"),
                feed.lookup(5, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )
            assertEquals(
                TaigaReleaseLookup(null, "unavailable"),
                feed.lookup(4, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )

            network.changeMode { mode = TaigaNetworkMode.CACHE_FIRST }
            assertEquals(
                TaigaReleaseLookup(version("5.34.1"), "stale"),
                feed.lookup(5, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )
            assertEquals(1, requests)

            network.changeMode { mode = TaigaNetworkMode.ONLINE }
            assertEquals(
                TaigaReleaseLookup(version("5.34.2"), "fresh"),
                feed.lookup(5, fetch, clock, TaigaReleaseLookupOptions(network = network)),
            )
            assertEquals(2, requests)
        }

    @Test
    fun failedRefreshDoesNotMakeTheLastSuccessfulReleaseFreshAgain() =
        runBlocking {
            val feed = TaigaReleaseFeed()
            val clock = TestTimeSource()
            val cached = version("5.34.1")

            assertEquals(TaigaReleaseLookup(cached, "fresh"), feed.lookup(5, { mapOf(5 to cached) }, clock))
            clock += RELEASE_CHECK_INTERVAL
            assertEquals(TaigaReleaseLookup(cached, "stale"), feed.lookup(5, { emptyMap() }, clock))
        }

    @Test
    fun failedRefreshWithCachedReleaseRetriesAfterFifteenMinutes() =
        runBlocking {
            val feed = TaigaReleaseFeed()
            val clock = TestTimeSource()
            val cached = version("5.34.1")
            val recovered = version("5.34.2")
            var calls = 0
            val fetch = {
                when (++calls) {
                    1 -> mapOf(5 to cached)
                    2 -> emptyMap()
                    else -> mapOf(5 to recovered)
                }
            }

            assertEquals(TaigaReleaseLookup(cached, "fresh"), feed.lookup(5, fetch, clock))
            clock += RELEASE_CHECK_INTERVAL
            assertEquals(TaigaReleaseLookup(cached, "stale"), feed.lookup(5, fetch, clock))
            clock += 15.minutes - 1.seconds
            assertEquals(TaigaReleaseLookup(cached, "stale"), feed.lookup(5, fetch, clock))
            assertEquals(2, calls)

            clock += 1.seconds
            assertEquals(TaigaReleaseLookup(recovered, "fresh"), feed.lookup(5, fetch, clock))
            assertEquals(3, calls)
            clock += 15.minutes
            assertEquals(TaigaReleaseLookup(recovered, "fresh"), feed.lookup(5, fetch, clock))
            assertEquals(3, calls)
        }

    @Test
    fun explicitCacheFirstLookupPersistsReleaseAcrossRestartAndOfflineNeverFetches() =
        runBlocking {
            var mode = TaigaNetworkMode.CACHE_FIRST
            val network = TaigaNetworkAccess { mode }
            val cache = TaigaReleaseCache(temporaryFolder.newFolder("release-cache").toPath())
            val feed = TaigaReleaseFeed()
            val expected = version("5.34.1")
            var calls = 0
            val fetch = {
                calls++
                mapOf(5 to expected)
            }

            assertEquals(
                "unavailable",
                feed.lookup(5, fetch, options = TaigaReleaseLookupOptions(network = network, cache = cache)).freshness,
            )
            assertEquals(0, calls)
            assertEquals(
                expected,
                feed
                    .lookup(
                        5,
                        fetch,
                        options = TaigaReleaseLookupOptions(network = network, explicit = true, cache = cache),
                    ).version,
            )
            assertEquals(1, calls)

            mode = TaigaNetworkMode.OFFLINE_ONLY
            val restarted = TaigaReleaseFeed()
            assertEquals(
                TaigaReleaseLookup(expected, "fresh"),
                restarted.lookup(5, fetch, options = TaigaReleaseLookupOptions(network = network, cache = cache)),
            )
            assertEquals(
                expected,
                restarted
                    .lookup(
                        5,
                        fetch,
                        options = TaigaReleaseLookupOptions(network = network, explicit = true, cache = cache),
                    ).version,
            )
            assertNull(
                restarted
                    .lookup(4, fetch, options = TaigaReleaseLookupOptions(network = network, cache = cache))
                    .version,
            )
            assertEquals(1, calls)
        }

    @Test
    fun staleDiskReleaseSurvivesFailedRefreshWithoutBecomingFresh() =
        runBlocking {
            val cache = TaigaReleaseCache(temporaryFolder.newFolder("stale-release").toPath())
            val expected = version("4.110.0")
            val recovered = version("4.110.1")
            val old = Instant.now().minus(Duration.ofHours(8))
            assertTrue(cache.write(mapOf(4 to expected), old))
            val feed = TaigaReleaseFeed()
            val network = TaigaNetworkAccess { TaigaNetworkMode.ONLINE }
            val clock = TestTimeSource()
            val options = TaigaReleaseLookupOptions(network = network, cache = cache)

            assertEquals(
                TaigaReleaseLookup(expected, "stale"),
                feed.lookup(4, { emptyMap() }, clock, options),
            )
            assertEquals(old, cache.read()?.retrievedAt)
            clock += 15.minutes - 1.seconds
            assertEquals(
                TaigaReleaseLookup(expected, "stale"),
                feed.lookup(4, { error("Retry too early") }, clock, options),
            )
            clock += 1.seconds
            assertEquals(
                TaigaReleaseLookup(recovered, "fresh"),
                feed.lookup(4, { mapOf(4 to recovered) }, clock, options),
            )
            assertEquals(mapOf(4 to recovered), cache.read()?.releases)
            assertTrue(requireNotNull(cache.read()).retrievedAt.isAfter(old))
        }

    @Test
    fun corruptReleaseCacheIsUnavailableOfflineWithoutFetching() =
        runBlocking {
            val root = temporaryFolder.newFolder("invalid-release").toPath()
            val cache = TaigaReleaseCache(root)
            Files.writeString(root.resolve("stable-releases.json"), "{not json")
            val network = TaigaNetworkAccess { TaigaNetworkMode.OFFLINE_ONLY }
            val feed = TaigaReleaseFeed()

            assertEquals(
                TaigaReleaseLookup(null, "unavailable"),
                feed.lookup(
                    4,
                    { error("Offline request") },
                    options = TaigaReleaseLookupOptions(network = network, explicit = true, cache = cache),
                ),
            )
        }

    private fun version(value: String): TaigaReleaseVersion = requireNotNull(TaigaReleaseVersion.parse(value))
}
