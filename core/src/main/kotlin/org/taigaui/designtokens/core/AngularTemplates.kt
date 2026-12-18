package org.taigaui.designtokens.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
    try {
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
            } catch (_: java.io.IOException) {
                checkCancelled()
                return unavailableNode()
            }
        awaitAngularWorker(process, checkCancelled)
        check(process.exitValue() == 0 && Files.size(output) <= 1_048_576) {
            "Template analysis unavailable. Check Node.js and the selected project."
        }
        return Json.parseToJsonElement(Files.readString(output)).jsonObject
    } finally {
        Files.deleteIfExists(output)
        adapterFiles.forEach { Files.deleteIfExists(work.resolve(it)) }
        Files.deleteIfExists(work)
    }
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
                    "message": "Cannot start Node.js. Select a local interpreter in WebStorm or check the CLI PATH."
                }],
                "integrations": {"playwright": null, "webmcp": null}
            }
            """.trimIndent(),
        ).jsonObject

private object AngularAdapter
