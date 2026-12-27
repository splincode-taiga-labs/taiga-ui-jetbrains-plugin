package org.taigaui.designtokens.icons

import org.taigaui.designtokens.core.BoundedUtf8BodySubscriber
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.NetworkRequestKind
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

internal fun readSvg(uri: URI): String {
    if (uri.scheme == "file") {
        val bytes = Files.newInputStream(Path.of(uri)).use { it.readNBytes(ICON_SVG_MAX_BYTES + 1) }
        if (bytes.size > ICON_SVG_MAX_BYTES) throw IOException("SVG exceeds the byte limit")
        return StandardCharsets.UTF_8
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }

    val request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).build()
    NetworkRequestDiagnostics.record(NetworkRequestKind.ICON_PREVIEW)
    val response = svgHttpClient.send(request) { BoundedUtf8BodySubscriber(ICON_SVG_MAX_BYTES.toLong()) }

    return response.body().takeIf { response.statusCode() in 200..299 }.orEmpty()
}

private val svgHttpClient by lazy {
    HttpClient
        .newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
}

internal const val ICON_SVG_MAX_BYTES = 1024 * 1024
