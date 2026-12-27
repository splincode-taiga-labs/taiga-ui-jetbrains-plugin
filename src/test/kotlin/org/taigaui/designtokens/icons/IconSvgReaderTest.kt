package org.taigaui.designtokens.icons

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files

class IconSvgReaderTest {
    @Test
    fun `local preview rejects oversized valid SVG before parsing`() {
        val file = Files.createTempFile("icon-reader", ".svg")

        try {
            val exact = svgOfSize(ICON_SVG_MAX_BYTES)
            Files.writeString(file, exact)
            assertEquals(exact, readSvg(file.toUri()))

            Files.writeString(file, svgOfSize(ICON_SVG_MAX_BYTES + 1))
            assertThrows(IOException::class.java) { readSvg(file.toUri()) }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `remote preview accepts exact byte limit and rejects excessive fixed or chunked responses`() {
        listOf(false, true).forEach { chunked ->
            val exact = svgOfSize(ICON_SVG_MAX_BYTES)
            withResponse(exact, chunked) { uri -> assertEquals(exact, readSvg(uri)) }
            withResponse(svgOfSize(ICON_SVG_MAX_BYTES + 1), chunked) { uri ->
                assertThrows(IOException::class.java) { readSvg(uri) }
            }
        }
    }

    private fun withResponse(
        svg: String,
        chunked: Boolean,
        action: (URI) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val bytes = svg.toByteArray()
        server.createContext("/icon.svg") { exchange ->
            exchange.use {
                it.sendResponseHeaders(200, if (chunked) 0 else bytes.size.toLong())
                runCatching { it.responseBody.use { stream -> stream.write(bytes) } }
            }
        }
        server.start()

        try {
            action(URI.create("http://127.0.0.1:${server.address.port}/icon.svg"))
        } finally {
            server.stop(0)
        }
    }

    private fun svgOfSize(size: Int): String {
        val start = """<svg width="16" height="16"><!--"""
        val end = "--></svg>"
        val remaining = size - start.length - end.length

        return start + "я".repeat(remaining / 2) + " ".repeat(remaining % 2) + end
    }
}
