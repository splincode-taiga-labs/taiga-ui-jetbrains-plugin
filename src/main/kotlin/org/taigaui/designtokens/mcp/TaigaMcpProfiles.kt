package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import java.nio.file.Path

@Service(Service.Level.APP)
@State(
    name = "TaigaMcpProfiles",
    storages = [Storage(value = "taiga-mcp-profiles.xml", roamingType = RoamingType.DISABLED)],
)
internal class TaigaMcpProfiles : SimplePersistentStateComponent<TaigaMcpProfiles.ProfileState>(ProfileState()) {
    var codexDirectory: String
        @Synchronized get() = state.codex.orEmpty()

        @Synchronized set(value) {
            state.codex = value.trim().ifEmpty { null }
        }

    var claudeDirectory: String
        @Synchronized get() = state.claude.orEmpty()

        @Synchronized set(value) {
            state.claude = value.trim().ifEmpty { null }
        }

    fun directory(client: TaigaMcpClient): Path? =
        when (client) {
            TaigaMcpClient.CODEX -> codexDirectory
            TaigaMcpClient.CLAUDE -> claudeDirectory
        }.takeIf(String::isNotEmpty)?.let(Path::of)

    internal class ProfileState : BaseState() {
        var codex by string()
        var claude by string()
    }
}
