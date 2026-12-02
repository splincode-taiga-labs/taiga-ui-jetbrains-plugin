package org.taigaui.designtokens.documentation.discovery

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.documentation.TaigaDocKind
import org.taigaui.designtokens.documentation.TaigaDocsService
import java.nio.file.Path

internal suspend fun loadTaigaApiCatalog(
    project: Project,
    source: Path,
    refresh: Boolean = false,
): TaigaApiCatalog? =
    withContext(Dispatchers.Default) {
        val docs = project.service<TaigaDocsService>()
        val snapshot = if (refresh) docs.refresh(source) else docs.snapshotFor(source)

        snapshot?.let(::TaigaApiCatalog)
    }

internal val TaigaDocKind.categoryLabel: String
    get() =
        when (this) {
            TaigaDocKind.COMPONENT -> "Components"
            TaigaDocKind.DIRECTIVE -> "Directives"
            TaigaDocKind.PIPE -> "Pipes"
            TaigaDocKind.SERVICE -> "Services"
            TaigaDocKind.TYPE -> "Types"
            TaigaDocKind.TOKEN -> "Tokens"
            TaigaDocKind.UTILITY -> "Utilities"
            TaigaDocKind.CLASS -> "Classes"
            TaigaDocKind.UNKNOWN -> "Other"
        }

internal fun taigaApiSource(
    project: Project,
    file: VirtualFile? = FileEditorManager.getInstance(project).selectedFiles.firstOrNull(),
): Path? = file?.takeIf { it.isInLocalFileSystem }?.path?.let(Path::of) ?: project.basePath?.let(Path::of)
