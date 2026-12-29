package org.taigaui.designtokens.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val MAX_TEMPLATE_REPORT_BYTES = 1_048_576

private val adapterFiles =
    listOf("worker", "scan", "contracts", "rules", "packages", "integrations", "compiler").map { "$it.mjs" } +
        "typescript.cjs"

internal fun scanAngularTemplates(
    root: Path,
    limit: Int,
    node: String? = "node",
    checkCancelled: () -> Unit = {},
): JsonObject {
    check(Files.isDirectory(root) && limit in 1..50) { "Select an Angular application directory." }
    checkCancelled()
    if (node == null) return unavailableNode()
    return withAngularWorker(Files.createTempDirectory("taiga-templates-")) { work ->
        val path = root.toRealPath().toString()
        val builder =
            ProcessBuilder(node, "--max-old-space-size=512", "worker.mjs", path, limit.toString())
                .directory(work.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().keys.removeIf { it.equals("NODE_OPTIONS", true) || it.equals("NODE_PATH", true) }
        val process =
            try {
                builder.start()
            } catch (_: IOException) {
                checkCancelled()
                null
            }
        finishAngularWorker(process, checkCancelled)
    }
}

internal inline fun withAngularWorker(
    work: Path,
    scan: (Path) -> JsonObject,
): JsonObject =
    try {
        adapterFiles.forEach { name ->
            val stream = angularWorkerResource(name)
            checkNotNull(stream).use { Files.copy(it, work.resolve(name)) }
        }
        scan(work)
    } finally {
        adapterFiles.forEach { Files.deleteIfExists(work.resolve(it)) }
        Files.deleteIfExists(work)
    }

internal fun finishAngularWorker(
    process: Process?,
    checkCancelled: () -> Unit,
): JsonObject {
    if (process == null) return unavailableNode()
    val output = awaitAngularWorker(process, checkCancelled)
    val report = readTemplateReport(process.exitValue(), output)
    checkCancelled()
    return report
}

internal fun readTemplateReport(
    exitCode: Int,
    output: ByteArray?,
): JsonObject {
    if (exitCode != 0 || output == null || output.size !in 1..MAX_TEMPLATE_REPORT_BYTES) return unavailableNode()

    // A version manager can exit successfully after printing its own diagnostic instead of starting Node.
    val report =
        try {
            Json.parseToJsonElement(output.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IOException) {
            null
        }
    return report?.takeIf(JsonObject::isTemplateReport) ?: unavailableNode()
}

internal fun awaitAngularWorker(
    process: Process,
    checkCancelled: () -> Unit,
): ByteArray? {
    // Drain concurrently so a normal report larger than the pipe buffer can finish.
    // Reading only one extra byte closes the pipe before a runaway launcher can fill the disk.
    val output = FutureTask { process.inputStream.use { it.readNBytes(MAX_TEMPLATE_REPORT_BYTES + 1) } }
    thread(isDaemon = true, name = "Taiga template report") { output.run() }
    try {
        val start = System.nanoTime()
        while (true) {
            checkCancelled()
            val bytes = if (output.isDone) output.get() else null
            if (bytes != null && (bytes.size > MAX_TEMPLATE_REPORT_BYTES || !process.isAlive)) {
                return bytes.takeIf { it.size <= MAX_TEMPLATE_REPORT_BYTES }
            }
            check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(60)) { "Template analysis timed out." }
            if (process.isAlive) process.waitFor(100, TimeUnit.MILLISECONDS) else Thread.sleep(100)
        }
    } catch (_: ExecutionException) {
        return null
    } finally {
        if (process.isAlive) process.destroyForcibly().waitFor()
        output.cancel(true)
    }
}

private fun unavailableNode(): JsonObject =
    Json
        .parseToJsonElement(
            """
            {
                "schemaVersion": 1, "status": "incomplete", "analyzed": 0, "partial": true, "findings": [],
                "skipped": [{
                    "file": ".", "reason": "node_unavailable",
                    "message": "Template analysis unavailable. Select a local Node.js interpreter in WebStorm Settings | Languages & Frameworks | JavaScript Runtime or check the CLI PATH."
                }],
                "integrations": {"playwright": null, "webmcp": null}
            }
            """.trimIndent(),
        ).jsonObject

internal fun angularWorkerResource(name: String) =
    AngularAdapter::class.java
        .getResourceAsStream("/angular-adapter/$name")

private object AngularAdapter
