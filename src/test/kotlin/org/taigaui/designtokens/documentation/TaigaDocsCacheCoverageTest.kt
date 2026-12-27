package org.taigaui.designtokens.documentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant

class TaigaDocsCacheCoverageTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val source = requireNotNull(TaigaDocsSources.forMajor(5))

    @Test
    fun `cache handles missing blank write read overwrite and invalidation`() {
        val root = temporaryFolder.newFolder("docs-cache").toPath()
        val cache = TaigaDocsCache(root)

        assertNull(cache.read(source))
        assertFalse(cache.write(source, "   "))

        assertTrue(cache.write(source, "first"))
        assertEquals("first", cache.read(source))

        assertTrue(cache.write(source, "second"))
        assertEquals("second", cache.read(source))

        assertTrue(cache.invalidate(source))
        assertNull(cache.read(source))
        assertFalse(cache.invalidate(source))
    }

    @Test
    fun `blank cached file is treated as absent`() {
        val root = temporaryFolder.newFolder("blank-cache").toPath()
        val cacheFile = root.resolve("${source.cacheKey}-llms-full.txt")

        Files.writeString(cacheFile, "   ")

        assertNull(TaigaDocsCache(root).read(source))
    }

    @Test
    fun `malformed UTF-8 on disk falls back to bundled documentation`() {
        val root = temporaryFolder.newFolder().toPath()
        val cache = TaigaDocsCache(root)
        val file = root.resolve("${source.cacheKey}-llms-full.txt")
        Files.write(file, docs("Invalid: ").toByteArray() + byteArrayOf(0xc3.toByte(), 0x28))
        val repository = TaigaDocsRepository(cache = cache, bundled = TaigaBundledDocs::load)

        assertNull(cache.read(source))
        assertEquals(TaigaDocsLoadOrigin.BUNDLED, repository.loadLocal(source)?.origin)
    }

    @Test
    fun `keeps the previous catalog when atomic replacement is unavailable`() {
        val root = temporaryFolder.newFolder("non-atomic-cache").toPath()
        assertTrue(TaigaDocsCache(root).write(source, "previous"))
        val cache =
            TaigaDocsCache(root) { temporary, target ->
                throw AtomicMoveNotSupportedException(temporary.toString(), target.toString(), "unsupported")
            }

        assertFalse(cache.write(source, "updated"))
        assertEquals("previous", cache.read(source))
        Files.list(root).use { files ->
            assertFalse(files.anyMatch { it.fileName.toString().endsWith(".tmp") })
        }
    }

    @Test
    fun `repository exposes cached fresh refresh and invalidate paths`() {
        val root = temporaryFolder.newFolder("repository-cache").toPath()
        val cache = TaigaDocsCache(root)
        var remote = docs("Remote")
        val repository =
            TaigaDocsRepository(
                fetcher = TaigaDocsFetcher { remote },
                cache = cache,
            )

        assertNull(repository.loadCached(source))

        val fresh = requireNotNull(repository.loadFresh(source))

        assertEquals(TaigaDocsLoadOrigin.REMOTE, fresh.origin)
        assertEquals(
            "Remote",
            fresh.index.entities
                .single()
                .description,
        )

        remote = docs("Updated")
        val refreshed = requireNotNull(repository.refresh(source))

        assertEquals(TaigaDocsLoadOrigin.REMOTE, refreshed.origin)
        assertEquals(
            "Updated",
            refreshed.index.entities
                .single()
                .description,
        )
        assertEquals(
            TaigaDocsLoadOrigin.DISK_CACHE,
            requireNotNull(repository.loadCached(source)).origin,
        )

        assertTrue(repository.invalidate(source))
        assertNull(repository.loadCached(source))
    }

    @Test
    fun `fresh load rejects blank and malformed remote content without replacing cache`() {
        val root = temporaryFolder.newFolder("invalid-fresh").toPath()
        val cache = TaigaDocsCache(root)

        assertNull(
            TaigaDocsRepository(
                fetcher = TaigaDocsFetcher { " " },
                cache = cache,
            ).loadFresh(source),
        )
        assertNull(
            TaigaDocsRepository(
                fetcher = TaigaDocsFetcher { "not documentation" },
                cache = cache,
            ).loadFresh(source),
        )
        assertNull(cache.read(source))
    }

    @Test
    fun `future cache timestamps retain local docs but do not suppress refresh`() {
        val root = temporaryFolder.newFolder("clock-skew-cache").toPath()
        val cache = TaigaDocsCache(root)
        val cacheFile = root.resolve("${source.cacheKey}-llms-full.txt")
        assertTrue(cache.write(source, docs("Cached")))
        val repository =
            TaigaDocsRepository(
                fetcher = TaigaDocsFetcher { error("Local loading must not fetch") },
                cache = cache,
            )
        assertFalse(requireNotNull(repository.loadCached(source)).refreshRecommended)

        val now = Instant.now()
        for (timestamp in listOf(now.plus(Duration.ofDays(1)), now.minus(Duration.ofDays(1)))) {
            Files.setLastModifiedTime(cacheFile, FileTime.from(timestamp))
            val local = requireNotNull(repository.loadCached(source))

            assertEquals(TaigaDocsLoadOrigin.DISK_CACHE, local.origin)
            assertEquals(
                "Cached",
                local.index.entities
                    .single()
                    .description,
            )
            assertTrue(local.refreshRecommended)
        }
    }

    private fun docs(description: String): String =
        listOf(
            "# components/Button",
            "- **Package**: `CORE`",
            description,
        ).joinToString("\n")
}
