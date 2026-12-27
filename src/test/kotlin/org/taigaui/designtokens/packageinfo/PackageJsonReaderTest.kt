package org.taigaui.designtokens.packageinfo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PackageJsonReaderTest {
    @Test
    fun `reads version metadata and supported export shapes`() {
        val file = Files.createTempFile("package", ".json")

        Files.writeString(
            file,
            """
            {
                "name": "  @taiga-ui/core  ",
                "version": "  5.0.0  ",
                "exports": {
                    "./styles/*": "./styles/*",
                    "./*": "./*"
                }
            }
            """.trimIndent(),
        )

        val reader = PackageJsonReader()
        val metadata = requireNotNull(reader.readMetadata(file))

        assertEquals("@taiga-ui/core", metadata.name)
        assertEquals("5.0.0", reader.readVersion(file))
        assertTrue(metadata.exportsStyles)
        assertTrue(metadata.exportsPackageRoot)
    }

    @Test
    fun `recognizes exact styles export and missing package root export`() {
        val file = Files.createTempFile("package-styles", ".json")

        Files.writeString(
            file,
            """{"name":"pkg","version":"1","exports":{"./styles":"./styles.css"}}""",
        )

        val metadata = requireNotNull(PackageJsonReader().readMetadata(file))

        assertTrue(metadata.exportsStyles)
        assertFalse(metadata.exportsPackageRoot)
    }

    @Test
    fun `returns null for missing unreadable and incomplete metadata`() {
        val root = Files.createTempDirectory("package-json-reader")
        val reader = PackageJsonReader()

        assertNull(reader.readMetadata(root.resolve("missing.json")))

        val directory = root.resolve("directory.json")
        Files.createDirectories(directory)
        assertNull(reader.readMetadata(directory))

        val missingName = root.resolve("missing-name.json")
        Files.writeString(missingName, """{"version":"1.0.0"}""")
        assertNull(reader.readMetadata(missingName))

        val missingVersion = root.resolve("missing-version.json")
        Files.writeString(missingVersion, """{"name":"pkg"}""")
        assertNull(reader.readMetadata(missingVersion))

        val blankName = root.resolve("blank-name.json")
        Files.writeString(blankName, """{"name":"   ","version":"1.0.0"}""")
        assertNull(reader.readMetadata(blankName))
    }

    @Test
    fun `bounds manifest bytes before parsing metadata`() {
        val file = Files.createTempFile("package-limit", ".json")
        try {
            val reader = PackageJsonReader()
            val manifest = """{"name":"@taiga-ui/core","version":"5.0.0"}"""
            val limit = 1024 * 1024
            Files.writeString(file, manifest + " ".repeat(limit - manifest.length))
            assertEquals("5.0.0", reader.readVersion(file))

            Files.writeString(file, manifest + " ".repeat(limit - manifest.length + 1))
            assertNull(reader.readMetadata(file))

            val prefix = manifest.dropLast(1) + ",\"description\":\""
            val suffix = "\"}"
            val characters = (limit - prefix.length - suffix.length) / 2 + 1
            Files.writeString(file, prefix + "é".repeat(characters) + suffix)
            assertTrue(Files.size(file) > limit)
            assertNull(reader.readMetadata(file))
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `preserves UTF-8 manifest decoding`() {
        val file = Files.createTempFile("package-encoding", ".json")
        try {
            val reader = PackageJsonReader()
            val manifest = """{"name":"@taiga-ui/core","version":"5.0.0"}"""
            Files.writeString(file, "\uFEFF" + manifest)
            assertEquals("5.0.0", reader.readVersion(file))

            val prefix = manifest.dropLast(1) + ",\"description\":\""
            Files.write(file, prefix.toByteArray() + byteArrayOf(0xc3.toByte(), 0x28) + "\"}".toByteArray())
            assertNull(reader.readMetadata(file))
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `uses only top level package identity`() {
        val file = Files.createTempFile("package-identity", ".json")
        try {
            Files.writeString(
                file,
                """{"config":{"name":"@taiga-ui/core","version":"5.0.0"},"name":"other","version":"4.0.0"}""",
            )

            val reader = PackageJsonReader()
            assertEquals("other", reader.readMetadata(file)?.name)
            assertEquals("4.0.0", reader.readVersion(file))

            Files.writeString(file, """{"config":{"name":"@taiga-ui/core","version":"5.0.0"}}""")
            assertNull(reader.readMetadata(file))

            Files.writeString(file, """{"name":"@taiga-ui/core","version":5,"config":{"version":"5.0.0"}}""")
            assertNull(reader.readMetadata(file))
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `rejects invalid JSON rather than accepting matching fragments`() {
        val file = Files.createTempFile("package-invalid", ".json")
        try {
            val reader = PackageJsonReader()
            for (content in listOf(
                """{"name":"@taiga-ui/core","version":"5.0.0"""",
                """{"name":"@taiga-ui/core","version":"5.0.0"} garbage""",
                """[{"name":"@taiga-ui/core","version":"5.0.0"}]""",
                """{"name":"@taiga-ui/core","version":"5.0.0",}""",
            )) {
                Files.writeString(file, content)
                assertNull(content, reader.readMetadata(file))
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `checks actual export subpaths and ignores explicit null targets`() {
        val file = Files.createTempFile("package-exports", ".json")
        try {
            val reader = PackageJsonReader()
            Files.writeString(
                file,
                """{"name":"pkg","version":"1","config":{"./styles":"./styles","./*":"./*"},"exports":{".":"./index.js"}}""",
            )
            val nestedKeys = requireNotNull(reader.readMetadata(file))
            assertFalse(nestedKeys.exportsStyles)
            assertFalse(nestedKeys.exportsPackageRoot)

            Files.writeString(file, """{"name":"pkg","version":"1","exports":{"./styles":null,"./*":null}}""")
            val denied = requireNotNull(reader.readMetadata(file))
            assertFalse(denied.exportsStyles)
            assertFalse(denied.exportsPackageRoot)

            Files.writeString(
                file,
                """{"name":"pkg","version":"1","exports":{"./styles/*":{"default":"./styles/*"},"./*":["./*"]}}""",
            )
            val advertised = requireNotNull(reader.readMetadata(file))
            assertTrue(advertised.exportsStyles)
            assertTrue(advertised.exportsPackageRoot)
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
