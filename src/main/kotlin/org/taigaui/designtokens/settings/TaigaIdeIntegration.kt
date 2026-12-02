package org.taigaui.designtokens.settings

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import java.nio.file.Path

internal fun taigaNetworkAccess(): TaigaNetworkAccess = service<TaigaDesignTokensSettings>().networkAccess

internal fun taigaIdeCacheRoot(): Path = Path.of(PathManager.getSystemPath(), "taiga-ui-companion")
