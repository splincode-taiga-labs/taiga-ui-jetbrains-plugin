package org.taigaui.designtokens.units

import com.intellij.codeInsight.hints.declarative.InlayHintsCollector
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.SharedBypassCollector
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLanguageInjectionHost

internal class EmbeddedRemInlayHintsProvider : InlayHintsProvider {
    override fun createCollector(
        file: PsiFile,
        editor: Editor,
    ): InlayHintsCollector = InjectedContentCollector(file)

    private class InjectedContentCollector(
        private val file: PsiFile,
    ) : SharedBypassCollector {
        private val injectionManager = InjectedLanguageManager.getInstance(file.project)

        override fun collectFromElement(
            element: PsiElement,
            sink: InlayTreeSink,
        ) {
            if (element === file) {
                addAngularHostHints(
                    file = file,
                    sink = sink,
                )
            }

            val host = element as? PsiLanguageInjectionHost ?: return

            injectionManager.enumerate(host) { injectedFile, _ ->
                when {
                    injectedFile.language.isStylesheetLanguage() ->
                        addStylesheetHints(
                            file = injectedFile,
                            content = injectedFile.text,
                            sink = sink,
                            mapOffset = { offset -> injectionManager.injectedToHost(injectedFile, offset) },
                        )

                    injectedFile.language.isHtmlLanguage() ->
                        addAngularTemplateHints(
                            file = injectedFile,
                            content = injectedFile.text,
                            sink = sink,
                            mapOffset = { offset -> injectionManager.injectedToHost(injectedFile, offset) },
                        )
                }
            }
        }
    }
}

private fun addAngularHostHints(
    file: PsiFile,
    sink: InlayTreeSink,
) {
    val hints =
        file.project
            .service<RemInlayHintCache>()
            .hints(file, RemInlayHintKind.ANGULAR_HOST) {
                AngularHostRemStyleBindingHintCollector.collect(file)
            }

    addHints(
        hints = hints,
        sink = sink,
        mapOffset = { it },
    )
}
