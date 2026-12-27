package org.taigaui.designtokens.documentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.ServerSocket
import java.net.URI
import kotlin.concurrent.thread

class HttpTaigaDocsFetcherCoverageTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `invalid UTF-8 snapshot cannot replace last good documentation`() {
        val original = "# components/Button\n- **Package**: `CORE`\nOriginal"
        val corrupt =
            "# components/Button\n- **Package**: `CORE`\nNew ".toByteArray() + byteArrayOf(0xc3.toByte(), 0x28)
        for (chunked in listOf(false, true)) {
            withServer(status = 200, bytes = corrupt, chunked = chunked) { uri ->
                val source = source(uri)
                val cache = TaigaDocsCache(temporary.newFolder().toPath())
                assertTrue(cache.write(source, original))
                val repository = TaigaDocsRepository(cache = cache)

                assertNull(repository.loadFresh(source))
                assertEquals(original, cache.read(source))
            }
        }
    }

    @Test
    fun `http fetcher returns body for successful response`() {
        withServer(status = 200, body = "Taiga docs") { uri ->
            val fetcher = newFetcher()

            assertEquals("Taiga docs", fetcher.fetch(source(uri)))
        }
    }

    @Test
    fun `http fetcher ignores non successful response`() {
        withServer(status = 503, body = "Unavailable") { uri ->
            val fetcher = newFetcher()

            assertNull(fetcher.fetch(source(uri)))
        }
    }

    @Test
    fun `http fetcher accepts exact byte limit and rejects oversized bodies`() {
        val atLimit = "я".repeat(TAIGA_DOCS_MAX_BYTES / 2)

        for (chunked in listOf(false, true)) {
            withServer(status = 200, body = atLimit, chunked = chunked) { uri ->
                assertEquals(atLimit, newFetcher().fetch(source(uri)))
            }
            withServer(status = 200, body = atLimit + "x", chunked = chunked) { uri ->
                assertTrue(
                    "Oversized response must be rejected (chunked=$chunked)",
                    newFetcher().fetch(source(uri)) == null,
                )
            }
        }
    }

    @Test
    fun `http fetcher converts connection failures to null`() {
        val socket = ServerSocket(0)
        val port = socket.localPort

        socket.close()

        val fetcher = newFetcher()

        assertNull(fetcher.fetch(source(URI.create("http://127.0.0.1:$port/docs"))))
    }

    private fun newFetcher(): TaigaDocsFetcher {
        val type =
            Class.forName(
                "org.taigaui.designtokens.documentation.HttpTaigaDocsFetcher",
            )
        val constructor = type.getDeclaredConstructor().apply { isAccessible = true }

        return constructor.newInstance() as TaigaDocsFetcher
    }

    private fun source(uri: URI): TaigaDocsSource =
        TaigaDocsSource(
            majorVersion = 5,
            contentUri = uri,
            documentationBaseUri = uri.resolve("/"),
            cacheKey = "coverage",
        )

    private fun withServer(
        status: Int,
        body: String,
        chunked: Boolean = false,
        block: (URI) -> Unit,
    ) = withServer(status, body.toByteArray(), chunked, block)

    private fun withServer(
        status: Int,
        bytes: ByteArray,
        chunked: Boolean = false,
        block: (URI) -> Unit,
    ) {
        ServerSocket(0).use { server ->
            val worker =
                thread(start = true, isDaemon = true) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()

                        generateSequence(reader::readLine)
                            .takeWhile(String::isNotEmpty)
                            .forEach { }

                        val reason = if (status in 200..299) "OK" else "Service Unavailable"
                        val output = socket.getOutputStream()

                        val framing = if (chunked) "Transfer-Encoding: chunked" else "Content-Length: ${bytes.size}"

                        output.write(
                            (
                                "HTTP/1.1 $status $reason\r\n" +
                                    "Content-Type: text/plain; charset=utf-8\r\n" +
                                    "$framing\r\n" +
                                    "Connection: close\r\n\r\n"
                            ).toByteArray(),
                        )
                        if (chunked) {
                            output.write("${bytes.size.toString(16)}\r\n".toByteArray())
                        }
                        output.write(bytes)
                        if (chunked) {
                            output.write("\r\n0\r\n\r\n".toByteArray())
                        }
                        output.flush()
                    }
                }

            block(URI.create("http://127.0.0.1:${server.localPort}/docs"))
            worker.join(5_000)
        }
    }
}
