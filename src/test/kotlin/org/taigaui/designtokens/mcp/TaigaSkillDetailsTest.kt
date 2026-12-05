package org.taigaui.designtokens.mcp

import org.junit.Assert.assertEquals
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
    fun showsConfiguredLocationsEvenWhenTheSkillIsMissing() {
        val root = directory.root.toPath()
        val shared = root.resolve("shared")
        val claude = root.resolve("custom-profile/skill")

        val details = taigaSkillDetails(mapOf("codex" to shared, "claude-code" to claude))

        assertEquals("Shared / Codex: $shared\nClaude Code: $claude", details)
    }

    @Test
    fun resolvesRelativeSymlinkTargetsEvenWhenTheyAreMissing() {
        val root = directory.root.toPath()
        val shared = root.resolve("shared")
        val claude = Files.createDirectory(root.resolve("custom-profile")).resolve("skill")
        try {
            Files.createSymbolicLink(claude, claude.parent.relativize(shared))
        } catch (error: IOException) {
            assumeNoException(error)
        }

        val details = taigaSkillDetails(mapOf("codex" to shared, "claude-code" to claude))

        assertEquals("Shared / Codex: $shared\nClaude Code: $claude\n  Symlink target: $shared", details)
    }
}
