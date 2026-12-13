package org.taigaui.designtokens.icons

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.lang.javascript.evaluation.JSTypeEvaluationLocationProvider
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.XmlElementVisitor
import com.intellij.psi.xml.XmlTag
import org.angular2.codeInsight.Angular2DeclarationsScope
import org.angular2.codeInsight.attributes.Angular2ApplicableDirectivesProvider
import org.taigaui.designtokens.documentation.TaigaDocumentationIcon
import org.taigaui.designtokens.documentation.documentationIcons
import org.taigaui.designtokens.documentation.taigaPackageName
import java.nio.file.Path

class UnknownTaigaIconInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : XmlElementVisitor() {
            private val catalog by lazy(LazyThreadSafetyMode.NONE) {
                val file = holder.file.originalFile.virtualFile ?: return@lazy null
                if (!file.isInLocalFileSystem) return@lazy null
                holder.file.project
                    .service<IconCompletionService>()
                    .inspectionCatalog(Path.of(file.path))
            }

            override fun visitXmlTag(tag: XmlTag) {
                ProgressManager.checkCanceled()
                for (icon in tag.staticTaigaIcons()) {
                    val local = catalog ?: return
                    val root = local.completeLocalRoot ?: return
                    if (local.svgSource(icon.name) == null) {
                        holder.reportUnknownIcon(tag, icon, local, root)
                    }
                }
            }
        }
}

private fun ProblemsHolder.reportUnknownIcon(
    tag: XmlTag,
    icon: TaigaDocumentationIcon,
    local: IconCatalog,
    root: Path,
) {
    val start = icon.startOffset - tag.textRange.startOffset
    val problem =
        problem(
            tag,
            "${icon.name} is absent from the local @taiga-ui/${root.parent.fileName} catalog. " +
                "Check the spelling or your custom icon resolver.",
        ).highlight(ProblemHighlightType.WEAK_WARNING)
            .range(TextRange.from(start, icon.name.length))
    for (name in local.suggestions(icon.name)) {
        problem.fix(ReplaceTaigaIconQuickFix(tag.project, icon.name, name))
    }
    problem.register()
}

@Suppress("ReturnCount")
private fun XmlTag.staticTaigaIcons(): List<TaigaDocumentationIcon> {
    if (attributes.none { it.value?.contains(ICON_PREFIX) == true }) return emptyList()
    val icons = documentationIcons().filter { it.name.startsWith(ICON_PREFIX) && it.attribute != "badge" }
    if (icons.isEmpty()) return icons
    return JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(containingFile) {
        val scope = Angular2DeclarationsScope(this)
        val directives = Angular2ApplicableDirectivesProvider(this).matched.filter(scope::contains)
        icons.filter { icon ->
            val receiver = directives.singleOrNull { directive -> directive.inputs.any { it.name == icon.attribute } }
            receiver != null &&
                receiver.sourceElement.taigaPackageName() == "@taiga-ui/core" &&
                receiver.getName() in ICON_RECEIVERS
        }
    }
}

private val ICON_RECEIVERS = setOf("TuiIcon", "TuiButton", "TuiWithIcons")
