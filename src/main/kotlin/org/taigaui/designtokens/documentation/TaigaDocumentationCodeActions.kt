package org.taigaui.designtokens.documentation

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project

/**
 * Owns source-changing card operations. Read-only documentation never authorizes
 * a write; each editor adapter rechecks its captured installed-API context.
 */
internal class TaigaDocumentationCodeActions(
    private val project: Project,
    private val onInvalidate: () -> Unit,
    private val onRefresh: (Boolean) -> Unit,
    private val onRenamed: (String) -> Unit,
) : Disposable {
    private val editors = TaigaDocumentationCardEditors(project)

    // Popup callbacks can outlive their card; never capture the editor adapters in them.
    private var viewToken = Any()

    val binding: TaigaDocumentationBindingEditor?
        get() = editors.binding

    fun prepareForView(
        request: TaigaQuickDocumentationHoverRequest,
        resolved: TaigaResolvedDocumentation,
        compactHover: Boolean,
    ) {
        viewToken = Any()
        if (compactHover) {
            editors.dispose()
        } else {
            val project = request.editor.project ?: return
            editors.prepare(
                request.editor,
                resolved,
                request.actionContext,
                request.isStillCurrent(project),
            )
        }
    }

    fun bindingAction(request: TaigaQuickDocumentationHoverRequest): ((String) -> String)? {
        if (editors.binding == null) return null
        val token = viewToken
        return { value ->
            if (viewToken !== token) {
                STALE_DOCUMENTATION_MESSAGE
            } else {
                editors.binding?.let { editor ->
                    applyCardChange(request) { editor.apply(value) }
                } ?: STALE_DOCUMENTATION_MESSAGE
            }
        }
    }

    fun templateEditAction(
        request: TaigaQuickDocumentationHoverRequest,
        resolved: TaigaResolvedDocumentation,
    ): ((TaigaDocumentationTemplateEdit) -> String)? {
        if (editors.template == null) return null
        val token = viewToken
        return { edit ->
            if (viewToken !== token) {
                STALE_DOCUMENTATION_MESSAGE
            } else {
                editors.template?.let { adapter ->
                    applyCardChange(request, focusEditor = edit.kind == TaigaTemplateEditKind.ADD_REQUIRED) {
                        val result =
                            if (edit in resolved.templateEdits()) {
                                adapter.apply(edit)
                            } else {
                                "Reopen the card before applying"
                            }
                        if (result.startsWith("Replaced")) edit.replacement?.let(onRenamed)
                        result
                    }
                } ?: STALE_DOCUMENTATION_MESSAGE
            }
        }
    }

    private fun applyCardChange(
        request: TaigaQuickDocumentationHoverRequest,
        focusEditor: Boolean = false,
        apply: () -> String,
    ): String {
        if (!request.actionContext.isCurrent()) {
            onInvalidate()
            return STALE_DOCUMENTATION_MESSAGE
        }
        val result = apply()
        if (result.startsWith("Applied") || result.startsWith("Added") || result.startsWith("Replaced")) {
            onInvalidate()
            if (focusEditor) focusTaigaDocumentationEditor(project, request.editor)
            onRefresh(focusEditor)
        }
        return result
    }

    override fun dispose() {
        viewToken = Any()
        editors.dispose()
    }
}
