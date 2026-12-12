package org.taigaui.designtokens.diagnostics

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.lang.javascript.evaluation.JSTypeEvaluationLocationProvider
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.XmlElementVisitor
import com.intellij.psi.xml.XmlTag
import org.angular2.codeInsight.Angular2DeclarationsScope
import org.angular2.codeInsight.attributes.Angular2ApplicableDirectivesProvider
import org.angular2.lang.expr.psi.Angular2TemplateBindings
import org.taigaui.designtokens.documentation.bindingName
import org.taigaui.designtokens.documentation.taigaPackageName

class TaigaSelectInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : XmlElementVisitor() {
            @Suppress("ReturnCount")
            override fun visitXmlTag(tag: XmlTag) {
                if (tag.name != "tui-data-list-wrapper") return
                ProgressManager.checkCanceled()
                val dropdown = tag.getAttribute("*tuiTextfieldDropdown") ?: return
                val field = tag.parentTag ?: return
                if (!tag.isPlainDropdown() || field.name != "tui-textfield") return
                val input = field.subTags.singleOrNull { it.name == "input" } ?: return
                if (!input.hasStaticSelect() || field.subTags.size != 2) return
                val file = tag.containingFile
                val documents = PsiDocumentManager.getInstance(tag.project)
                if (documents.getCachedDocument(file)?.let { !documents.isCommitted(it) } == true) return
                val verified =
                    JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(file) {
                        input.matchesInstalled(KIT, "TuiSelectDirective") &&
                            field.matchesInstalled(CORE, "TuiTextfieldComponent") &&
                            tag.matchesInstalled(KIT, "TuiDataListWrapperComponent") &&
                            tag.matchesInstalled(
                                CORE,
                                "TuiTextfieldDropdownDirective",
                                Angular2TemplateBindings.get(dropdown),
                            )
                    }
                if (verified) {
                    holder.registerProblem(
                        dropdown,
                        "Taiga UI 4.69.0 Select uses legacy options here. Add the static new attribute " +
                            "to tui-data-list-wrapper so the dropdown can open.",
                    )
                }
            }
        }
}

private const val KIT = "@taiga-ui/kit"
private const val CORE = "@taiga-ui/core"

private fun XmlTag.isPlainDropdown(): Boolean =
    attributes.map { it.bindingName() }.sorted() == listOf("*tuiTextfieldDropdown", "[items]") &&
        getAttribute("*tuiTextfieldDropdown")?.value.isNullOrBlank() &&
        subTags.isEmpty()

private fun XmlTag.hasStaticSelect(): Boolean =
    attributes.any { it.bindingName() == "tuiSelect" && it.value.isNullOrBlank() } &&
        attributes.none { it.bindingName().startsWith("*") }

private fun XmlTag.matchesInstalled(
    packageName: String,
    symbol: String,
    bindings: Angular2TemplateBindings? = null,
): Boolean {
    ProgressManager.checkCanceled()
    val scope = Angular2DeclarationsScope(this)
    // Structural directives match the implicit ng-template, not the wrapper element.
    val provider =
        if (bindings == null) {
            Angular2ApplicableDirectivesProvider(this)
        } else {
            Angular2ApplicableDirectivesProvider(bindings)
        }
    val receiver =
        provider.matched.singleOrNull {
            it.getName() == symbol && scope.contains(it)
        } ?: return false
    return receiver.sourceElement.isVerifiedPackage(packageName)
}

@Suppress("ReturnCount")
private fun PsiElement.isVerifiedPackage(packageName: String): Boolean {
    if (taigaPackageName() != packageName) return false
    val file = containingFile.originalFile.virtualFile ?: return false
    val root =
        generateSequence(file.parent) { it.parent }
            .take(12)
            .firstOrNull { it.path.endsWith("/node_modules/$packageName") } ?: return false
    val manifest = root.findChild("package.json") ?: return false
    val json = (manager.findFile(manifest) as? JsonFile)?.topLevelValue as? JsonObject ?: return false
    return (json.findProperty("name")?.value as? JsonStringLiteral)?.value == packageName &&
        (json.findProperty("version")?.value as? JsonStringLiteral)?.value == "4.69.0"
}
