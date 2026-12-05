package org.taigaui.designtokens.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class TaigaBundledAgentSkillTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun installsScriptsAndCliFromThePluginArchive() {
        val home = temporaryFolder.root.toPath()
        val staging = temporaryFolder.newFolder().toPath()
        val java = Path.of(System.getProperty("java.home"), "bin", "java")
        val archive = requireNotNull(javaClass.getResourceAsStream("/taiga-agent-skills.zip"))
        val source = archive.use { unpackTaigaAgentSkill(it, staging, java) }
        val destination = home.resolve("skills/$SKILL_NAME")

        copyMissingTaigaAgentSkill(source, destination)

        assertTrue(Files.isRegularFile(destination.resolve("SKILL.md")))
        assertTrue(Files.isRegularFile(destination.resolve("scripts/taiga")))
        assertTrue(Files.isRegularFile(destination.resolve("scripts/taiga.cmd")))
        assertEquals(java.toString(), Files.readString(destination.resolve("runtime/java-path")).trimEnd())
        Files.list(destination.resolve("runtime/lib")).use { libraries ->
            assertTrue(libraries.anyMatch { it.fileName.toString().startsWith("taiga-") })
        }
    }

    @Test
    fun preservesAnExistingSkillDirectory() {
        val source = temporaryFolder.newFolder().toPath()
        val destination = temporaryFolder.newFolder().toPath()
        Files.writeString(source.resolve("SKILL.md"), "bundled")
        Files.writeString(destination.resolve("SKILL.md"), "existing")

        copyMissingTaigaAgentSkill(source, destination)

        assertEquals("existing", Files.readString(destination.resolve("SKILL.md")))
    }
}
