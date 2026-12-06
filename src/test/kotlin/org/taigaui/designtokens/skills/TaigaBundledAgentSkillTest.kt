package org.taigaui.designtokens.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class TaigaBundledAgentSkillTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun installsEveryBundledSkillIncludingReviewAndLocalRuntime() {
        val home = temporaryFolder.root.toPath()
        val staging = temporaryFolder.newFolder().toPath()
        val java = Path.of(System.getProperty("java.home"), "bin", "java")
        val archive = requireNotNull(javaClass.getResourceAsStream("/taiga-agent-skills.zip"))
        val sources = archive.use { unpackTaigaAgentSkills(it, staging, java) }
        val shared = home.resolve(".agents/skills")

        sources.forEach { syncTaigaAgentSkill(it, shared, emptyList()) }

        assertEquals(
            listOf("taiga-ui", "taiga-ui-doctor", "taiga-ui-migration", "taiga-ui-review", "taiga-ui-webstorm-mcp"),
            bundledTaigaSkillNames,
        )
        assertEquals(bundledTaigaSkillNames, sources.map { it.fileName.toString() })
        sources.forEach {
            assertTrue(Files.isRegularFile(shared.resolve(it.fileName).resolve("SKILL.md")))
        }
        assertTrue(Files.isRegularFile(shared.resolve("taiga-ui/references/angular-ui-validation.md")))
        val destination = shared.resolve("taiga-ui-webstorm-mcp")
        assertTrue(Files.isRegularFile(destination.resolve("scripts/taiga")))
        assertTrue(Files.isRegularFile(destination.resolve("scripts/taiga.cmd")))
        assertEquals(java.toString(), Files.readString(destination.resolve("runtime/java-path")).trimEnd())
        Files.list(destination.resolve("runtime/lib")).use { libraries ->
            assertTrue(libraries.anyMatch { it.fileName.toString().startsWith("taiga-") })
        }
    }

    @Test
    fun updatesManagedSkillsRemovesStaleFilesAndRepairsMissingProfileEntries() {
        val source = source("first")
        val shared = temporaryFolder.newFolder().toPath()
        val profile = temporaryFolder.newFolder().toPath()
        val installed = shared.resolve(source.fileName)
        val linked = profile.resolve(source.fileName)
        assumeSymlinks(profile, source)
        Files.writeString(source.resolve("old.txt"), "old")
        syncTaigaAgentSkill(source, shared, listOf(profile))

        Files.writeString(source.resolve("SKILL.md"), "second")
        Files.delete(source.resolve("old.txt"))
        syncTaigaAgentSkill(source, shared, listOf(profile))

        assertEquals("second", Files.readString(installed.resolve("SKILL.md")))
        assertEquals("second", Files.readString(linked.resolve("SKILL.md")))
        assertTrue(Files.isSymbolicLink(linked))
        assertEquals(installed.toRealPath(), linked.toRealPath())
        val skillFile = installed.resolve("SKILL.md")
        Files.setLastModifiedTime(skillFile, FileTime.fromMillis(1_000))
        val modified = Files.getLastModifiedTime(skillFile)
        syncTaigaAgentSkill(source, shared, listOf(profile))
        assertEquals(modified, Files.getLastModifiedTime(skillFile))
        assertFalse(Files.exists(installed.resolve("old.txt")))
        assertFalse(Files.exists(linked.resolve("old.txt")))
        Files.delete(installed.resolve("SKILL.md"))
        syncTaigaAgentSkill(source, shared, listOf(profile))
        assertEquals("second", Files.readString(installed.resolve("SKILL.md")))

        val secondProfile = temporaryFolder.newFolder().toPath()
        syncTaigaAgentSkill(source, shared, listOf(secondProfile))
        assertEquals("second", Files.readString(secondProfile.resolve(source.fileName).resolve("SKILL.md")))
    }

    @Test
    fun preservesExistingUnmanagedSkillDirectories() {
        val source = source("bundled")
        val shared = temporaryFolder.newFolder().toPath()
        val destination = Files.createDirectory(shared.resolve(source.fileName))
        Files.writeString(destination.resolve("SKILL.md"), "existing")

        syncTaigaAgentSkill(source, shared, emptyList())

        assertEquals("existing", Files.readString(destination.resolve("SKILL.md")))
    }

    @Test
    fun preservesLegacyProfileDirectoryAndExternalSymlinksDuringUpdate() {
        val source = source("updated")
        val shared = temporaryFolder.newFolder().toPath()
        val legacy = temporaryFolder.newFolder().toPath()
        val other = temporaryFolder.newFolder().toPath()
        assumeSymlinks(other, source)
        val oldSkill = Files.createDirectory(legacy.resolve(source.fileName))
        Files.writeString(oldSkill.resolve("SKILL.md"), "legacy")
        val link = other.resolve(source.fileName)
        val unavailable = other.resolve("user-managed-target")
        Files.createSymbolicLink(link, unavailable)

        syncTaigaAgentSkill(source, shared, listOf(legacy, other))

        assertEquals("updated", Files.readString(shared.resolve(source.fileName).resolve("SKILL.md")))
        assertEquals("legacy", Files.readString(oldSkill.resolve("SKILL.md")))
        assertEquals(unavailable, Files.readSymbolicLink(link))
    }

    private fun assumeSymlinks(
        root: Path,
        target: Path,
    ) {
        try {
            Files.delete(Files.createSymbolicLink(root.resolve("probe"), target))
        } catch (error: IOException) {
            assumeNoException(error)
        } catch (error: UnsupportedOperationException) {
            assumeNoException(error)
        }
    }

    private fun source(content: String): Path =
        Files.createDirectory(temporaryFolder.newFolder().toPath().resolve("taiga-test")).also {
            Files.writeString(it.resolve("SKILL.md"), content)
        }
}
