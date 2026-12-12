package org.taigaui.designtokens.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.options.ex.Settings
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import org.taigaui.designtokens.mcp.TaigaMcpProfiles
import org.taigaui.designtokens.mcp.TaigaMcpStatusPanel
import org.taigaui.designtokens.skills.TaigaAgentSkillInstaller
import java.awt.Component
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.JCheckBox

internal class TaigaDesignTokensConfigurable : BoundConfigurable("Taiga UI") {
    override fun createPanel(): DialogPanel {
        val settings = service<TaigaDesignTokensSettings>()

        return panel {
            group("Design tokens") {
                row {
                    checkBox("Show completion preview")
                        .bindSelected(settings::showCompletionPreview)
                        .comment("Show resolved values and color swatches beside the selected token suggestion.")
                }
                row {
                    checkBox("Show hover popup")
                        .bindSelected(settings::showHoverPopup)
                        .comment("Show token values and their sources when you hover over a var(--tui-…) reference.")
                }
            }

            group("API documentation") {
                row {
                    checkBox("Show API cards on hover")
                        .bindSelected(settings::showApiCardsOnHover)
                        .comment(
                            "Open Taiga UI API cards automatically. The Show Taiga UI Card action is always available.",
                        )
                }
            }

            networkAccess(settings)
            mcpAccess(settings)
            developerIntelligence()

            group("Plugin management") {
                row {
                    link(
                        "Open Plugins settings",
                    ) { event -> openSettings(event.source as Component, PLUGINS_SETTINGS_ID) }
                        .comment("Enable or disable Taiga xUI Community in the Installed tab.")
                }
            }
        }
    }
}

private fun Panel.networkAccess(settings: TaigaDesignTokensSettings) {
    group("Network access") {
        buttonsGroup {
            row {
                radioButton("Online (default)", TaigaNetworkMode.ONLINE)
                    .comment(
                        "Allows automatic documentation and icon downloads, " +
                            "release checks, and update notifications. Cached data may still be used.",
                    )
            }
            row {
                radioButton("Cache first", TaigaNetworkMode.CACHE_FIRST)
                    .comment(
                        "Uses local data without background requests. " +
                            "Refresh documentation manually and check releases on explicit request.",
                    )
            }
            row {
                radioButton("Offline only", TaigaNetworkMode.OFFLINE_ONLY)
                    .comment(
                        "Uses installed, bundled, and cached data without plugin network requests. " +
                            "Suitable for restricted or offline environments.",
                    )
            }
        }.bind(settings::networkMode)
    }
}

private fun Panel.mcpAccess(settings: TaigaDesignTokensSettings) {
    group("MCP access") {
        lateinit var toolsEnabled: Cell<JCheckBox>
        row {
            toolsEnabled =
                checkBox("Expose Taiga UI tools via MCP")
                    .bindSelected(settings::exposeMcpTools)
                    .comment(
                        "Control access for all connected clients. Restart the IDE if the client's tool list does not update.",
                    )
        }
        row {
            checkBox("Allow write operations via MCP")
                .bindSelected(settings::allowMcpChanges)
                .enabledIf(toolsEnabled.selected)
                .comment(
                    "Allow Taiga UI tools to modify project files and run migrations after confirmation.",
                )
        }
        val connect = ActionManager.getInstance().getAction("TaigaUI.ConnectWebStormMcp")
        if (connect != null) {
            row {
                button("Connect WebStorm MCP...") { event ->
                    val context = DataManager.getInstance().getDataContext(event.source as Component)
                    val actionEvent =
                        AnActionEvent.createEvent(context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                    ActionUtil.performAction(connect, actionEvent)
                }.comment("Configure Codex or Claude Code for the current project.")
            }
        }
        row {
            cell(TaigaMcpStatusPanel(connect != null)).align(AlignX.FILL)
        }
        agentProfiles()
        row {
            link(
                "Open MCP Server settings",
            ) { event -> openSettings(event.source as Component, MCP_SETTINGS_ID) }
                .comment(
                    "Manage AI client connections and, where supported, individual Taiga UI tools. " +
                        "If MCP Server is disabled, enable it in Plugins.",
                )
        }
    }
}

private fun Panel.agentProfiles() {
    val profiles = service<TaigaMcpProfiles>()
    collapsibleGroup("Advanced agent profiles") {
        row("Codex profile:") {
            textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFolderDescriptor())
                .bindText(profiles::codexDirectory)
                .validationOnApply { profilePathError(it.text)?.let(::error) }
                .comment("Select the directory containing config.toml. Leave blank for the IDE profile.")
        }
        row("Claude Code profile:") {
            textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFolderDescriptor())
                .bindText(profiles::claudeDirectory)
                .validationOnApply { profilePathError(it.text)?.let(::error) }
                .comment("Select the directory containing .claude.json. Leave blank for the IDE profile.")
        }
        onApply { service<TaigaAgentSkillInstaller>().installSelectedClaudeProfile() }
    }
}

private fun profilePathError(text: String): String? =
    try {
        if (text.isBlank() || Path.of(text.trim()).isAbsolute) null else "Select an absolute directory path."
    } catch (_: InvalidPathException) {
        "Select a valid directory path."
    }

private const val PLUGINS_SETTINGS_ID = "preferences.pluginManager"
private const val MCP_SETTINGS_ID = "com.intellij.mcpserver.settings"

private fun openSettings(
    component: Component,
    configurableId: String,
) {
    val context = DataManager.getInstance().getDataContext(component)
    val settings = Settings.KEY.getData(context)
    if (settings != null) {
        settings.select(settings.find(configurableId) ?: settings.find(PLUGINS_SETTINGS_ID))
    } else {
        ShowSettingsUtil.getInstance().showSettingsDialog(
            CommonDataKeys.PROJECT.getData(context),
            { configurable -> configurable is SearchableConfigurable && configurable.id == configurableId },
            null,
        )
    }
}
