package org.taigaui.designtokens.events

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder

internal data class HostEventPluginCompletionContext(
    val prefix: String,
    val usedModifierIdentities: Set<String>,
    val kind: Kind,
) {
    enum class Kind {
        EVENT,
        MODIFIER,
    }

    companion object {
        fun parse(sourceBeforeCaret: String): HostEventPluginCompletionContext? =
            sourceBeforeCaret
                .takeIf { source -> source.startsWith('(') }
                ?.drop(1)
                ?.let(::parseEventChain)

        fun findBeforeCaret(
            text: CharSequence,
            caretOffset: Int,
        ): HostEventPluginCompletionContext? = sourceBeforeCaret(text, caretOffset)?.let(::parse)

        fun findAfterTyping(
            text: CharSequence,
            caretOffset: Int,
            charTyped: Char,
        ): HostEventPluginCompletionContext? =
            sourceBeforeCaret(text, caretOffset)
                ?.plus(charTyped)
                ?.let(::parse)

        private fun parseEventChain(eventChain: String): HostEventPluginCompletionContext? {
            if (!eventChain.contains('.')) {
                val prefix = eventChain.substringAfterLast('>')
                val targetIsValid =
                    '>' !in eventChain ||
                        eventChain.substringBeforeLast('>').all { character ->
                            character.isEventNameCharacter() && character != '>'
                        }

                return prefix
                    .takeIf { value ->
                        targetIsValid &&
                            value.all { character -> character.isEventNameCharacter() }
                    }?.let { value ->
                        HostEventPluginCompletionContext(
                            prefix = value,
                            usedModifierIdentities = emptySet(),
                            kind = Kind.EVENT,
                        )
                    }
            }

            val separatorIndex = eventChain.lastIndexOf('.')

            return separatorIndex
                .takeIf { index -> index > 0 }
                ?.let { index ->
                    parseCompletedChain(eventChain.substring(0, index))?.let { usedModifiers ->
                        HostEventPluginCompletionContext(
                            prefix = eventChain.substring(index + 1),
                            usedModifierIdentities = usedModifiers,
                            kind = Kind.MODIFIER,
                        )
                    }
                }
        }

        private fun sourceBeforeCaret(
            text: CharSequence,
            caretOffset: Int,
        ): String? {
            val safeOffset = caretOffset.coerceIn(0, text.length)
            val searchStart = maxOf(0, safeOffset - MAX_BINDING_LENGTH)
            val openingParenthesis =
                (safeOffset - 1 downTo searchStart)
                    .firstOrNull { index -> text[index] == '(' || text[index].isBindingBoundary() }
                    ?.takeIf { index -> text[index] == '(' }

            return openingParenthesis?.let { start ->
                text.subSequence(start, safeOffset).toString()
            }
        }

        private fun parseCompletedChain(chain: String): Set<String>? {
            val parts = chain.split('.')
            val firstModifierIndex = parts.indexOfFirst { part -> EventPluginModifier.parse(part) != null }
            val event =
                if (firstModifierIndex > 0) {
                    parts.take(firstModifierIndex).joinToString(".")
                } else {
                    chain
                }
            val modifierSources =
                if (firstModifierIndex > 0) {
                    parts.drop(firstModifierIndex)
                } else {
                    emptyList()
                }
            val modifiers = modifierSources.mapNotNull(EventPluginModifier::parse)
            val identities = modifiers.map(EventPluginModifier::completionIdentity)

            return identities
                .takeIf {
                    isCompleteEvent(event) &&
                        modifiers.size == modifierSources.size &&
                        identities.distinct().size == identities.size
                }?.toSet()
        }

        private fun isCompleteEvent(event: String): Boolean {
            val firstPart = event.substringBefore('.').lowercase()

            return if (firstPart == "keydown" || firstPart == "keyup") {
                AngularExtendedKeyEventSupport.isValid(event)
            } else {
                event.isNotBlank() && !event.contains('.')
            }
        }

        private fun Char.isEventNameCharacter(): Boolean =
            isLetterOrDigit() || this == '-' || this == '_' || this == '>'

        private fun Char.isBindingBoundary(): Boolean =
            isWhitespace() || this == '\'' || this == '"' || this == '{' || this == '}' || this == ',' || this == ':'

        private const val MAX_BINDING_LENGTH = 160
    }
}

private data class EventPluginCompletion(
    val source: String,
    val presentableText: String = source,
    val identity: String = source,
    val typeText: String = "Taiga UI event modifier",
    val description: String? = null,
)

internal fun HostEventPluginCompletionContext.toLookupElements(closingDelimiter: Char?): List<LookupElement> =
    when (kind) {
        HostEventPluginCompletionContext.Kind.EVENT -> EVENT_PLUGIN_EVENT_COMPLETIONS
        HostEventPluginCompletionContext.Kind.MODIFIER ->
            EVENT_PLUGIN_MODIFIER_COMPLETIONS.filterNot { completion ->
                completion.identity in usedModifierIdentities
            }
    }.asSequence()
        .filter { completion -> completion.source.startsWith(prefix, ignoreCase = true) }
        .map { completion -> completion.toLookupElement(closingDelimiter) }
        .toList()

private fun EventPluginCompletion.toLookupElement(closingDelimiter: Char?): LookupElement {
    val modifierDescription = EventPluginModifier.parse(source)?.description

    return LookupElementBuilder
        .create(source)
        .withPresentableText(presentableText)
        .withTypeText(typeText, true)
        .let { element ->
            closingDelimiter
                ?.let { delimiter -> element.withInsertHandler(hostClosingDelimiterDeduplicationHandler(delimiter)) }
                ?: element
        }.let { element ->
            (description ?: modifierDescription)
                ?.let { text -> element.withTailText(" — $text", true) }
                ?: element
        }
}

private fun EventPluginModifier.completionIdentity(): String =
    when {
        source == "silent" -> "zoneless"
        source.startsWith("debounce~") -> "debounce"
        source.startsWith("throttle~") -> "throttle"
        else -> source
    }

private val EVENT_PLUGIN_EVENT_COMPLETIONS =
    listOf(
        EventPluginCompletion(
            source = "longtap",
            typeText = "Taiga UI event",
            description = "Fires for a long press or context-menu gesture.",
        ),
        EventPluginCompletion(
            source = "resize",
            typeText = "Taiga UI event",
            description = "Fires when the element dimensions change using ResizeObserver.",
        ),
        EventPluginCompletion(
            source = "visualViewport",
            typeText = "Taiga UI global event target",
            description = "Targets the browser VisualViewport when followed by '>'.",
        ),
    )

private val EVENT_PLUGIN_MODIFIER_COMPLETIONS =
    listOf(
        EventPluginCompletion("capture"),
        EventPluginCompletion("once"),
        EventPluginCompletion("passive"),
        EventPluginCompletion("prevent"),
        EventPluginCompletion("self"),
        EventPluginCompletion("silent", identity = "zoneless"),
        EventPluginCompletion("zoneless"),
        EventPluginCompletion("stop"),
        EventPluginCompletion("debounce~300ms", "debounce~<delay>ms", "debounce"),
        EventPluginCompletion("debounce~2s", "debounce~<delay>s", "debounce"),
        EventPluginCompletion("throttle~300ms", "throttle~<delay>ms", "throttle"),
        EventPluginCompletion("throttle~2s", "throttle~<delay>s", "throttle"),
    )

internal fun hostClosingDelimiterDeduplicationHandler(closingDelimiter: Char): InsertHandler<LookupElement> =
    InsertHandler { context, _ ->
        val text = context.document.charsSequence
        val startOffset = context.startOffset.coerceIn(0, text.length)
        val endOffset = minOf(text.length, startOffset + HOST_BINDING_COMPLETION_SCAN_LENGTH)
        val duplicateOffset =
            (startOffset until (endOffset - 1).coerceAtLeast(startOffset))
                .takeWhile { index -> text[index] != '\'' && text[index] != '"' }
                .firstOrNull { index ->
                    text[index] == closingDelimiter && text[index + 1] == closingDelimiter
                }

        duplicateOffset?.let { offset ->
            context.document.deleteString(offset + 1, offset + 2)
        }
    }

private const val HOST_BINDING_COMPLETION_SCAN_LENGTH = 200
