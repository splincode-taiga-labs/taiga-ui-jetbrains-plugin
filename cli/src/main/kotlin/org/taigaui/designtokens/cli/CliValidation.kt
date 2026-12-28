package org.taigaui.designtokens.cli

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.diagnostics.TaigaAppFinder
import org.taigaui.designtokens.diagnostics.TaigaDoctorPackage
import org.taigaui.designtokens.diagnostics.TaigaDoctorReport
import org.taigaui.designtokens.diagnostics.TaigaProjectDoctor
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException

private const val ALIGNMENT = "TaigaPackageVersionMismatch"
private const val MAX_MANIFEST_BYTES = 1_048_576
private val IDE_RULES =
    mapOf(
        "TaigaIconButtonName" to "requires_angular_psi",
        "TaigaSelectName" to "requires_angular_psi",
        "TaigaSelectMissingNew" to "requires_angular_psi",
        "TaigaSelectMissingOptionValue" to "requires_angular_psi",
        "InternalTaigaUIDesignToken" to "requires_effective_styles",
        "UnknownTaigaUIIcon" to "requires_angular_psi",
    )
private val RELEASE = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")

internal fun validateProject(args: CliArguments): CliResponse {
    val root = args.project.toAbsolutePath().normalize()
    if (!Files.isDirectory(root)) return cliError(2, "usage", "Select an existing application directory.")
    val validation = Validation(root, args.value == "packages")
    return try {
        validation.inspect()
        validation.result()
    } catch (_: CancellationException) {
        validation.result("cancelled")
    } catch (_: IOException) {
        cliError(3, "io_error", "Cannot read validation inputs.")
    } catch (_: SecurityException) {
        cliError(3, "io_error", "Cannot access validation inputs.")
    }
}

private class Validation(
    private val root: Path,
    private val packagesOnly: Boolean,
) {
    private val doctor = TaigaProjectDoctor()
    private val findings = mutableListOf<JsonObject>()
    private val analyzed = mutableListOf<String>()
    private val skipped = mutableListOf<JsonObject>()

    fun inspect() {
        checkCancellation()
        val finder = TaigaAppFinder(root, ::checkCancellation)
        finder.readAngularProjects()
        Files.walkFileTree(root, emptySet(), 6, finder)
        if (finder.partial) skip(".", "discovery_incomplete")
        val scopes = finder.directories.toList().ifEmpty { listOf(root) }
        scopes.sortedBy { relative(it) }.forEach { inspectApp(it) }
        checkCancellation()
    }

    private fun inspectApp(app: Path) {
        checkCancellation()
        val scope = relative(app)
        val manifest = app.resolve("package.json")
        val config = if (Files.exists(manifest)) readManifest(manifest) else JsonObject(emptyMap())
        if (config == null) return skip(scope, "invalid_manifest")
        val packages =
            TaigaProjectDoctor.RELEASE_PACKAGES.sorted().mapNotNull { name ->
                inspectDependency(app, scope, config, name)
            }
        val report = doctor.compareReleases(packages)
        val reference = report.reference?.takeIf { it.name == "@taiga-ui/core" }
        if (reference != null) {
            if (reference.version.substringBefore('.') in setOf("4", "5")) {
                recordFindings(scope, report, reference.name)
            } else {
                skip(scope, "unsupported_version")
            }
        }
    }

    private fun inspectDependency(
        app: Path,
        scope: String,
        config: JsonObject,
        name: String,
    ): TaigaDoctorPackage? {
        checkCancellation()
        val path =
            generateSequence(app, Path::getParent)
                .map { it.resolve("node_modules/$name/package.json") }
                .firstOrNull { Files.exists(it) }
        if (path == null) {
            if (name == "@taiga-ui/core" || config.declares(name)) skip(scope, "missing_dependency", name)
            return null
        }
        val metadata = readManifest(path)
        val version = metadata?.string("version")
        return if (metadata?.string("name") != name || version == null || !RELEASE.matches(version)) {
            skip(scope, "invalid_dependency", name)
            null
        } else {
            TaigaDoctorPackage(name, version, path, null)
        }
    }

    private fun recordFindings(
        scope: String,
        report: TaigaDoctorReport,
        referenceName: String,
    ) {
        analyzed.add(scope)
        for (entry in report.packages.filter { it.expectedVersion != null }) {
            findings.add(
                buildJsonObject {
                    put("id", ALIGNMENT)
                    put("severity", "warning")
                    put("status", "confirmed")
                    put("scope", scope)
                    if (entry.manifest.startsWith(root)) put("file", relative(entry.manifest))
                    put("package", entry.name)
                    put("installed", entry.version)
                    put("expected", entry.expectedVersion)
                    put("reference", referenceName)
                },
            )
        }
    }

    private fun relative(path: Path): String = root.relativize(path).joinToString("/").ifEmpty { "." }

    private fun skip(
        scope: String,
        reason: String,
        name: String? = null,
    ) {
        skipped.add(
            buildJsonObject {
                put("scope", scope)
                put("reason", reason)
                if (name != null) put("package", name)
                put("id", ALIGNMENT)
            },
        )
    }

    fun result(reason: String? = null): CliResponse {
        if (reason != null) skip(".", reason)
        if (!packagesOnly) {
            for ((id, requirement) in IDE_RULES) {
                skipped.add(
                    buildJsonObject {
                        put("id", id)
                        put("reason", requirement)
                    },
                )
            }
        }
        val partial = skipped.isNotEmpty() || analyzed.isEmpty()
        val status =
            when {
                partial -> "incomplete"
                findings.isNotEmpty() -> "findings"
                else -> "clean"
            }
        val data =
            buildJsonObject {
                put("schemaVersion", 1)
                put("status", status)
                put("partial", partial)
                put("findings", findings.jsonArray { it })
                put(
                    "coverage",
                    buildJsonObject {
                        put("rule", ALIGNMENT)
                        put("analyzed", analyzed.jsonStrings())
                        put("skipped", skipped.jsonArray { it })
                    },
                )
            }
        return CliResponse(
            data,
            when (status) {
                "incomplete" -> 4
                "findings" -> 1
                else -> 0
            },
        )
    }
}

private fun readManifest(path: Path): JsonObject? {
    if (!Files.isRegularFile(path) || Files.size(path) > MAX_MANIFEST_BYTES) return null
    return try {
        Json.parseToJsonElement(Files.readString(path)) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
}

private fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.length <= 128 }

private fun JsonObject.declares(name: String): Boolean =
    listOf("dependencies", "devDependencies", "peerDependencies").any {
        (get(it) as? JsonObject)?.containsKey(name) == true
    }

private fun checkCancellation() {
    if (Thread.currentThread().isInterrupted) throw CancellationException()
}
