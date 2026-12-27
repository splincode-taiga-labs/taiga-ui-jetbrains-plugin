package org.taigaui.designtokens.events

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInsight.daemon.impl.HighlightInfoFilter
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

class EventPluginKeyEventHighlightInfoFilter : HighlightInfoFilter {
    override fun accept(
        highlightInfo: HighlightInfo,
        psiFile: PsiFile?,
    ): Boolean =
        psiFile?.let { file ->
            when {
                isSuppressedAngularHostBindingDiagnostic(highlightInfo, file) -> false
                highlightInfo.severity.compareTo(HighlightSeverity.WEAK_WARNING) < 0 -> true
                !isPotentiallyConflictingInspection(highlightInfo) -> true
                else -> !isFalseExtendedKeyEventDiagnostic(highlightInfo, file)
            }
        } ?: true

    private fun isSuppressedAngularHostBindingDiagnostic(
        highlightInfo: HighlightInfo,
        psiFile: PsiFile,
    ): Boolean =
        hostBindingAtHighlight(highlightInfo, psiFile)
            ?.let { hostBinding ->
                if (GlobalEventPluginBindingSupport.isValid(hostBinding.source)) {
                    shouldSuppressGlobalEventDiagnostic(highlightInfo, hostBinding)
                } else {
                    shouldSuppressEventPluginDiagnostic(highlightInfo, hostBinding)
                }
            } == true

    private fun shouldSuppressGlobalEventDiagnostic(
        highlightInfo: HighlightInfo,
        hostBinding: AngularHostEventBinding,
    ): Boolean =
        isPotentiallyConflictingInspection(highlightInfo) &&
            rangesIntersect(
                highlightInfo.startOffset,
                highlightInfo.endOffset,
                hostBinding.startOffset,
                hostBinding.endOffset,
            )

    private fun shouldSuppressEventPluginDiagnostic(
        highlightInfo: HighlightInfo,
        hostBinding: AngularHostEventBinding,
    ): Boolean =
        EventPluginBinding
            .parse(hostBinding.source)
            ?.let { binding ->
                when {
                    highlightInfo.severity.compareTo(HighlightSeverity.WEAK_WARNING) < 0 ->
                        modifierRanges(hostBinding, binding).any { range ->
                            rangesIntersect(
                                highlightInfo.startOffset,
                                highlightInfo.endOffset,
                                range.startOffset,
                                range.endOffset,
                            )
                        }

                    isPotentiallyConflictingInspection(highlightInfo) ->
                        rangesIntersect(
                            highlightInfo.startOffset,
                            highlightInfo.endOffset,
                            hostBinding.startOffset,
                            hostBinding.endOffset,
                        )

                    else -> false
                }
            } ?: false

    private fun modifierRanges(
        hostBinding: AngularHostEventBinding,
        binding: EventPluginBinding,
    ): List<TextRange> {
        var startOffset = hostBinding.startOffset + 1 + binding.event.length + 1

        return binding.modifiers.map { modifier ->
            TextRange(startOffset, startOffset + modifier.source.length).also { range ->
                startOffset = range.endOffset + 1
            }
        }
    }

    private fun hostBindingAtHighlight(
        highlightInfo: HighlightInfo,
        psiFile: PsiFile,
    ): AngularHostEventBinding? =
        sequenceOf(
            highlightInfo.startOffset,
            highlightInfo.startOffset + 1,
            highlightInfo.endOffset - 1,
        ).map { offset -> offset.coerceIn(0, maxOf(0, psiFile.textLength - 1)) }
            .distinct()
            .mapNotNull { offset -> AngularHostBindingSupport.findAt(psiFile, offset) }
            .firstOrNull()

    private fun isPotentiallyConflictingInspection(highlightInfo: HighlightInfo): Boolean =
        highlightInfo.inspectionToolId?.let(CONFLICTING_INSPECTIONS::contains) != false

    private fun isFalseExtendedKeyEventDiagnostic(
        highlightInfo: HighlightInfo,
        psiFile: PsiFile,
    ): Boolean =
        EventPluginBindingAtOffsetFinder
            .find(
                file = psiFile,
                text = psiFile.text,
                offset = highlightInfo.startOffset,
            )?.takeIf { reference -> AngularExtendedKeyEventSupport.isValid(reference.binding.event) }
            ?.let { reference ->
                val eventStart = reference.startOffset + 1
                val eventEnd = eventStart + reference.binding.event.length

                rangesIntersect(
                    highlightInfo.startOffset,
                    highlightInfo.endOffset,
                    eventStart,
                    eventEnd,
                )
            } == true

    private fun rangesIntersect(
        firstStart: Int,
        firstEnd: Int,
        secondStart: Int,
        secondEnd: Int,
    ): Boolean = firstStart < secondEnd && firstEnd > secondStart

    private companion object {
        val CONFLICTING_INSPECTIONS =
            setOf(
                "AngularUndefinedBinding",
                "HtmlUnknownAttribute",
            )
    }
}
