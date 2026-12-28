package org.taigaui.designtokens.packageinfo

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import java.nio.file.Files
import java.nio.file.Path

data class PackageJsonMetadata(
    val name: String,
    val version: String,
    val exportsStyles: Boolean,
    val exportsPackageRoot: Boolean,
)

class PackageJsonReader {
    fun readVersion(packageJson: Path): String? = readMetadata(packageJson)?.version

    fun readMetadata(packageJson: Path): PackageJsonMetadata? =
        readBoundedPackageJson(packageJson)?.let(::parseMetadata)

    private fun parseMetadata(content: String): PackageJsonMetadata? {
        val root =
            try {
                GSON.fromJson(content, JsonObject::class.java)
            } catch (_: JsonParseException) {
                null
            } ?: return null
        val name = root.readProperty("name")
        val version = root.readProperty("version")
        val exports = root.get("exports") as? JsonObject

        return if (name == null || version == null) {
            null
        } else {
            PackageJsonMetadata(
                name = name,
                version = version,
                exportsStyles = exports?.advertises("./styles") == true || exports?.advertises("./styles/*") == true,
                exportsPackageRoot = exports?.advertises("./*") == true,
            )
        }
    }

    private fun JsonObject.readProperty(key: String): String? =
        get(key)
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString
            ?.trim()
            ?.takeIf(String::isNotEmpty)

    // This is a declared export shape, not a resolution of conditions or target paths.
    private fun JsonObject.advertises(key: String): Boolean =
        get(key)?.let { it.isJsonObject || it.isJsonArray || (it.isJsonPrimitive && it.asJsonPrimitive.isString) } ==
            true

    private companion object {
        val GSON = GsonBuilder().setStrictness(Strictness.STRICT).create()
    }
}

internal fun readBoundedPackageJson(packageJson: Path): String? =
    runCatching {
        if (!Files.isRegularFile(packageJson)) return null
        if (Files.size(packageJson) !in 1..MAX_MANIFEST_BYTES.toLong()) return null
        val bytes = Files.newInputStream(packageJson).use { it.readNBytes(MAX_MANIFEST_BYTES + 1) }
        bytes.takeIf { it.size <= MAX_MANIFEST_BYTES }?.decodeToString(throwOnInvalidSequence = true)
    }.getOrNull()

private const val MAX_MANIFEST_BYTES = 1024 * 1024
