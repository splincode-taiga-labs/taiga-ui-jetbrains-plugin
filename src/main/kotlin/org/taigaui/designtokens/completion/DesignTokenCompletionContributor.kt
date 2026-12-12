package org.taigaui.designtokens.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.css.CSSLanguage
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import org.taigaui.designtokens.cache.RefreshCallback
import org.taigaui.designtokens.index.isValidDesignTokenName
import org.taigaui.designtokens.project.DesignTokenCatalogEntry
import java.nio.file.Path

class DesignTokenCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(
        parameters: CompletionParameters,
        result: CompletionResultSet,
    ) {
        val request = parameters.toDesignTokenCompletionRequest() ?: return
        val previewController = request.project.service<DesignTokenCompletionPreviewController>()
        val entries =
            request.project
                .service<DesignTokenCompletionService>()
                .entriesFor(
                    request.sourceFile,
                    designTokenCompletionRefresh(request.project, request.editor),
                ).orEmpty()
        val catalogNames = entries.map(DesignTokenCatalogEntry::name).toSet()
        val matchingResult = result.withPrefixMatcher(request.prefix)

        previewController.ensureAttached()

        result.runRemainingContributors(parameters) { completionResult ->
            val lookupString = completionResult.lookupElement.lookupString
            val normalizedToken = normalizeDesignTokenLookupString(lookupString)

            if (
                normalizedToken == null ||
                (
                    normalizedToken.isValidDesignTokenName() &&
                        normalizedToken !in catalogNames
                )
            ) {
                result.passResult(completionResult)
            }
        }

        entries
            .filterNot(DesignTokenCatalogEntry::isPackageConstant)
            .sortedWith(COMPLETION_ENTRY_COMPARATOR)
            .forEach { entry ->
                matchingResult.addElement(entry.toLookupElement())
            }
        result.stopHere()
    }
}

internal fun DesignTokenCatalogEntry.toLookupElement(): LookupElementBuilder {
    val base =
        LookupElementBuilder
            .create(name)
            .withTypeText(sourceLabel, true)
            .withInsertHandler { insertionContext, _ ->
                removeExistingTokenSuffix(insertionContext)
            }
    val decorated =
        if (deprecation == null) {
            base
        } else {
            base
                .withStrikeoutness(true)
                .withTailText(" (deprecated)", true)
        }

    return decorated
}

private fun CompletionParameters.toDesignTokenCompletionRequest(): DesignTokenCompletionRequest? =
    position
        .language
        .takeIf { language -> language.isKindOf(CSSLanguage.INSTANCE) }
        ?.let {
            editor.designTokenSourceFilePath()?.let { sourceFile ->
                DesignTokenCompletionContextFinder
                    .find(
                        text = editor.document.immutableCharSequence,
                        offset = editor.caretModel.offset,
                    )?.let { completionContext ->
                        DesignTokenCompletionRequest(
                            project = originalFile.project,
                            editor = editor,
                            sourceFile = sourceFile,
                            prefix = completionContext.prefix,
                        )
                    }
            }
        }

private fun Editor.designTokenSourceFilePath(): Path? {
    val sourceDocument = (document as? DocumentWindow)?.delegate ?: document

    return FileDocumentManager
        .getInstance()
        .getFile(sourceDocument)
        ?.path
        ?.let(::pathOrNull)
}

private fun designTokenCompletionRefresh(
    project: Project,
    editor: Editor,
): RefreshCallback<Editor> =
    RefreshCallback(
        owner = editor,
        kind = DESIGN_TOKEN_COMPLETION_REFRESH,
        isActivePredicate = { currentEditor -> !currentEditor.isDisposed },
    ) { currentEditor ->
        val currentContext =
            DesignTokenCompletionContextFinder.find(
                text = currentEditor.document.immutableCharSequence,
                offset = currentEditor.caretModel.offset,
            )

        if (currentContext != null) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(currentEditor)
        }
    }

private data class DesignTokenCompletionRequest(
    val project: Project,
    val editor: Editor,
    val sourceFile: Path,
    val prefix: String,
)

private fun removeExistingTokenSuffix(context: InsertionContext) {
    val document = context.document
    val text = document.charsSequence
    var suffixEnd = context.tailOffset

    while (suffixEnd < text.length && text[suffixEnd].isTokenNameCharacter()) {
        suffixEnd++
    }

    if (suffixEnd > context.tailOffset) {
        document.deleteString(context.tailOffset, suffixEnd)
    }
}

internal fun pathOrNull(value: String): Path? = runCatching { Path.of(value) }.getOrNull()

private val COMPLETION_ENTRY_COMPARATOR =
    compareByDescending<DesignTokenCatalogEntry> { entry -> entry.completionPriority }
        .thenBy(DesignTokenCatalogEntry::name)

private const val DESIGN_TOKEN_COMPLETION_REFRESH = "design-token-completion"
