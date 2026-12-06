package org.taigaui.designtokens.mcp

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files

class TaigaSkillDetailsTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun showsEachSkillAndItsStatus() {
        val root = directory.root.toPath()
        val shared = root.resolve("shared")
        val claude = root.resolve("custom-profile/skills")
        val skill = Files.createDirectories(shared.resolve("taiga-ui-review"))
        Files.writeString(skill.resolve("SKILL.md"), "review")

        val details = taigaSkillDetails(mapOf("shared" to shared, "claude-code" to claude), listOf("taiga-ui-review"))

        assertTrue(details.contains("taiga-ui-review (installed, existing): $skill"))
        assertTrue(details.contains("taiga-ui-review (missing): ${claude.resolve("taiga-ui-review")}"))
    }

    @Test
    fun resolvesRelativeSymlinkTargetsEvenWhenTheyAreMissing() {
        val root = directory.root.toPath()
        val shared = root.resolve("shared")
        val claude = Files.createDirectory(root.resolve("custom-profile"))
        val target = shared.resolve("taiga-ui-review")
        val link = claude.resolve("taiga-ui-review")
        try {
            Files.createSymbolicLink(link, claude.relativize(target))
        } catch (error: IOException) {
            assumeNoException(error)
        }

        val details = taigaSkillDetails(mapOf("shared" to shared, "claude-code" to claude), listOf("taiga-ui-review"))

        assertTrue(details.contains("Symlink target: $target"))
        assertTrue(details.contains("taiga-ui-review (missing): $link"))
    }
}
