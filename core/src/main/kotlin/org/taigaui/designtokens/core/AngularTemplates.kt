package org.taigaui.designtokens.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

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
    val work = Files.createTempDirectory("taiga-templates-")
    val output = work.resolve("report.json")
    return try {
        adapterFiles.forEach { name ->
            val stream = AngularAdapter::class.java.getResourceAsStream("/angular-adapter/$name")
            checkNotNull(stream).use { Files.copy(it, work.resolve(name)) }
        }
        val path = root.toRealPath().toString()
        val builder =
            ProcessBuilder(node, "--max-old-space-size=512", "worker.mjs", path, limit.toString())
                .directory(work.toFile())
                .redirectOutput(output.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().keys.removeIf { it.equals("NODE_OPTIONS", true) || it.equals("NODE_PATH", true) }
        val process =
            try {
                builder.start()
            } catch (_: IOException) {
                checkCancelled()
                null
            }
        if (process == null) {
            unavailableNode()
        } else {
            awaitAngularWorker(process, checkCancelled)
            val report = readTemplateReport(process.exitValue(), output)
            checkCancelled()
            report
        }
    } finally {
        Files.deleteIfExists(output)
        adapterFiles.forEach { Files.deleteIfExists(work.resolve(it)) }
        Files.deleteIfExists(work)
    }
}

private fun readTemplateReport(
    exitCode: Int,
    output: Path,
): JsonObject {
    if (exitCode != 0) return unavailableNode()

    // A version manager can exit successfully after printing its own diagnostic instead of starting Node.
    val report =
        try {
            if (Files.size(output) in 1..1_048_576) {
                Json.parseToJsonElement(Files.readString(output)) as? JsonObject
            } else {
                null
            }
        } catch (_: SerializationException) {
            null
        } catch (_: IOException) {
            null
        }
    return report?.takeIf(JsonObject::isTemplateReport) ?: unavailableNode()
}

private fun JsonObject.isTemplateReport(): Boolean {
    val findings = get("findings") as? JsonArray
    val skipped = get("skipped") as? JsonArray
    val analyzed = get("analyzed") as? JsonPrimitive
    val count = analyzed?.intOrNull
    if (findings == null || skipped == null || count == null) return false
    val partial = skipped.isNotEmpty()
    val minimum = if (partial) 0 else 1

    val status =
        when {
            partial -> "incomplete"
            findings.isNotEmpty() -> "findings"
            else -> "clean"
        }
    return analyzed?.isString == false &&
        count >= minimum &&
        get("schemaVersion") == JsonPrimitive(1) &&
        get("status") == JsonPrimitive(status) &&
        get("partial") == JsonPrimitive(partial)
}

internal fun awaitAngularWorker(
    process: Process,
    checkCancelled: () -> Unit,
) {
    try {
        val start = System.nanoTime()
        while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
            checkCancelled()
            check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(60)) { "Template analysis timed out." }
        }
        checkCancelled()
    } finally {
        if (process.isAlive) process.destroyForcibly().waitFor()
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

private object AngularAdapter
