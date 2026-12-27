package org.taigaui.designtokens.events

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.util.TextRange
import com.intellij.polySymbols.PolySymbol
import com.intellij.polySymbols.PolySymbolQualifiedName
import com.intellij.polySymbols.completion.PolySymbolCodeCompletionItem
import com.intellij.polySymbols.query.PolySymbolQueryExecutorFactory

class TypeScriptHostEventPluginCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(
        parameters: CompletionParameters,
        result: CompletionResultSet,
    ) {
        val request = parameters.toAngularHostCompletionRequest() ?: return
        val eventContext = HostEventPluginCompletionContext.parse(request.nameBeforeCaret)

        when {
            request.nameBeforeCaret.startsWith('[') ->
                addAngularBindingCompletions(parameters, result, request)

            eventContext != null ->
                addEventCompletions(parameters, result, request, eventContext)

            else ->
                addHtmlAttributeCompletions(parameters, result, request)
        }

        result.stopHere()
    }
}

private fun addAngularBindingCompletions(
    parameters: CompletionParameters,
    result: CompletionResultSet,
    request: AngularHostCompletionRequest,
) {
    val queryExecutor = PolySymbolQueryExecutorFactory.create(request.context.hostObject)
    val patchedResult =
        result.withPrefixMatcher(
            result.prefixMatcher.cloneWithPrefix(request.nameBeforeCaret),
        )
    val nativeItems =
        queryExecutor
            .codeCompletionQuery(
                listOf(
                    PolySymbolQualifiedName[
                        "js",
                        "properties",
                        request.nameBeforeCaret,
                    ],
                ),
                request.nameBeforeCaret.length,
            ).run()
    val existingClosingDelimiter = request.existingClosingDelimiter(parameters)

    nativeItems.forEach { item ->
        item
            .withHostClosingDelimiterDeduplication(existingClosingDelimiter)
            .addToResult(parameters, patchedResult)
    }
}

private fun addEventCompletions(
    parameters: CompletionParameters,
    result: CompletionResultSet,
    request: AngularHostCompletionRequest,
    context: HostEventPluginCompletionContext,
) {
    val existingClosingDelimiter = request.existingClosingDelimiter(parameters)
    val standardEvents =
        if (context.kind == HostEventPluginCompletionContext.Kind.EVENT) {
            parameters.originalFile.project
                .standardHtmlHostCompletions()
                .events
                .asSequence()
                .filter { event -> event.startsWith(context.prefix, ignoreCase = true) }
                .map { event ->
                    LookupElementBuilder
                        .create(event)
                        .withTypeText("DOM event", true)
                        .let { element ->
                            existingClosingDelimiter
                                ?.let { delimiter ->
                                    element.withInsertHandler(
                                        hostClosingDelimiterDeduplicationHandler(delimiter),
                                    )
                                } ?: element
                        }
                }.toList()
        } else {
            emptyList()
        }
    val standardNames = standardEvents.map(LookupElement::getLookupString).toSet()
    val taigaItems =
        context
            .toLookupElements(existingClosingDelimiter)
            .filterNot { item -> item.lookupString in standardNames }

    result
        .withPrefixMatcher(context.prefix)
        .addAllElements(standardEvents + taigaItems)
}

private fun addHtmlAttributeCompletions(
    parameters: CompletionParameters,
    result: CompletionResultSet,
    request: AngularHostCompletionRequest,
) {
    val prefix = request.nameBeforeCaret
    val items =
        parameters.originalFile.project
            .standardHtmlHostCompletions()
            .attributes
            .asSequence()
            .filter { attribute -> attribute.startsWith(prefix, ignoreCase = true) }
            .map { attribute ->
                LookupElementBuilder
                    .create(attribute)
                    .withTypeText("HTML attribute", true)
            }.toList()

    result
        .withPrefixMatcher(prefix)
        .addAllElements(items)
}

private data class AngularHostCompletionRequest(
    val context: AngularHostPropertyContext,
    val nameBeforeCaret: String,
)

private fun AngularHostCompletionRequest.existingClosingDelimiter(parameters: CompletionParameters): Char? {
    val delimiter =
        when (nameBeforeCaret.firstOrNull()) {
            '(' -> ')'
            '[' -> ']'
            else -> null
        }
    val caretOffset = parameters.editor.caretModel.offset

    return delimiter?.takeIf { candidate ->
        parameters.editor.document.charsSequence
            .getOrNull(caretOffset) == candidate
    }
}

private fun PolySymbolCodeCompletionItem.withHostClosingDelimiterDeduplication(
    closingDelimiter: Char?,
): PolySymbolCodeCompletionItem =
    closingDelimiter
        ?.let { delimiter ->
            withInsertHandlerAdded(
                hostClosingDelimiterDeduplicationHandler(delimiter),
                PolySymbol.Priority.LOWEST,
            )
        } ?: this

private fun CompletionParameters.toAngularHostCompletionRequest(): AngularHostCompletionRequest? {
    val caretOffset = editor.caretModel.offset
    val context =
        AngularHostBindingSupport.findPropertyContext(
            originalFile,
            (caretOffset - 1).coerceAtLeast(0),
        ) ?: return null
    val endOffset = caretOffset.coerceIn(context.nameStartOffset, context.nameEndOffset)
    val nameBeforeCaret =
        editor.document.getText(
            TextRange(context.nameStartOffset, endOffset),
        )

    return AngularHostCompletionRequest(context, nameBeforeCaret)
}
