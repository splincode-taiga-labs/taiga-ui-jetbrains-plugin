package org.taigaui.designtokens.completion

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.css.CssDeclaration
import com.intellij.psi.util.PsiTreeUtil
import org.taigaui.designtokens.documentation.DesignTokenReferenceAtOffsetFinder
import org.taigaui.designtokens.index.isInternalDesignToken
import org.taigaui.designtokens.project.DesignTokenCatalogEntry
import org.taigaui.designtokens.project.DesignTokenCatalogSource

class InternalDesignTokenInspection :
    LocalInspectionTool(),
    DumbAware {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitFile(file: PsiFile) {
                val source = file.virtualFile?.takeIf { it.isLocalStylesheet() } ?: return
                val path = source.path
                if ("/node_modules/" in path || "/.yarn/" in path || "--tui-const" !in file.viewProvider.contents) {
                    return
                }
                val catalog = file.designTokenCatalogForInspection() ?: return
                inspectConstants(file, holder, catalog)
            }
        }
}

private fun inspectConstants(
    file: PsiFile,
    holder: ProblemsHolder,
    catalog: List<DesignTokenCatalogEntry>,
) {
    val constants =
        catalog
            .filter { it.source == DesignTokenCatalogSource.INSTALLED_PACKAGE }
            .filter { it.name.isInternalDesignToken() && it.deprecation == null }
            .associateByTo(mutableMapOf(), DesignTokenCatalogEntry::name)
    if (constants.isEmpty()) return
    val declarations = PsiTreeUtil.findChildrenOfType(file, CssDeclaration::class.java)
    // A selector-local declaration can shadow a package constant outside the global index.
    declarations.forEach { constants.remove(it.propertyName) }
    for (declaration in declarations) {
        ProgressManager.checkCanceled()
        val value = declaration.value ?: continue
        for (reference in DesignTokenReferenceAtOffsetFinder.findAll(value.text)) {
            val entry = constants[reference.name] ?: continue
            holder
                .problem(
                    value,
                    "Internal Taiga UI constant ${entry.name} from ${entry.sourceLabel}. " +
                        "Prefer a public token that matches this usage.",
                ).highlight(ProblemHighlightType.WEAK_WARNING)
                .range(TextRange(reference.startOffset, reference.endOffset))
                .register()
        }
    }
}

internal fun DesignTokenCatalogEntry.isPackageConstant(): Boolean =
    name.isInternalDesignToken() &&
        (source == DesignTokenCatalogSource.INSTALLED_PACKAGE || source == DesignTokenCatalogSource.CATALOG_ONLY)

internal fun List<DesignTokenCatalogEntry>.suggestedTokenNames(): List<String> =
    filterNot(DesignTokenCatalogEntry::isPackageConstant).map(DesignTokenCatalogEntry::name)
