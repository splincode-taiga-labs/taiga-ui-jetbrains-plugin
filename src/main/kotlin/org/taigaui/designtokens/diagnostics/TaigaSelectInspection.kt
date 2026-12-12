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
                if (!tag.isPlainDropdown()) return
                val verified =
                    tag.inVerifiedSelect {
                        tag.matchesTaiga469(KIT, "TuiDataListWrapperComponent")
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

class TaigaSelectOptionValueInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : XmlElementVisitor() {
            @Suppress("ReturnCount")
            override fun visitXmlTag(tag: XmlTag) {
                if (tag.name != "tui-data-list") return
                if (tag.attributes.singleOrNull()?.bindingName() != "*tuiTextfieldDropdown") return
                ProgressManager.checkCanceled()
                val buttons = tag.subTags
                val missing = buttons.filter { it.isPlainOption(OPTION) }
                if (missing.isEmpty()) return
                val example = buttons.firstOrNull { it.isPlainOption(BOUND_OPTION) } ?: return
                val verified =
                    tag.inVerifiedSelect {
                        tag.matchesTaiga469(CORE, "TuiDataListComponent") &&
                            example.matchesTaiga469(CORE, "TuiOptionWithValue", requiredInput = "value")
                    }
                if (!verified) return
                missing.forEach { it.checkOptionValue(holder) }
            }
        }
}

private fun XmlTag.checkOptionValue(holder: ProblemsHolder) {
    val option = getAttribute("tuiOption") ?: return
    if (matchesTaiga469(CORE, "TuiOptionNew")) {
        holder.registerProblem(
            option,
            "Taiga UI 4.69.0 Select cannot select this option. Bind [value] to the item " +
                "to activate TuiOptionWithValue.",
        )
    }
}

private val OPTION = setOf("tuiOption", "new")
private val BOUND_OPTION = OPTION + "[value]"

private fun XmlTag.isPlainOption(expected: Set<String>): Boolean =
    name == "button" &&
        attributes.size == expected.size &&
        attributes.map { it.bindingName() }.toSet() == expected &&
        subTags.isEmpty()

@Suppress("ReturnCount")
private fun XmlTag.inVerifiedSelect(checkReceivers: () -> Boolean): Boolean {
    val dropdown = getAttribute("*tuiTextfieldDropdown") ?: return false
    val field = parentTag ?: return false
    if (!dropdown.value.isNullOrBlank() || field.name != "tui-textfield" || field.subTags.size != 2) return false
    val input = field.subTags.singleOrNull { it.name == "input" } ?: return false
    if (!input.hasStaticSelect()) return false
    val file = containingFile
    val documents = PsiDocumentManager.getInstance(project)
    if (documents.getCachedDocument(file)?.let { !documents.isCommitted(it) } == true) return false
    return JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(file) {
        input.matchesTaiga469(KIT, "TuiSelectDirective") &&
            field.matchesTaiga469(CORE, "TuiTextfieldComponent") &&
            matchesTaiga469(CORE, "TuiTextfieldDropdownDirective", Angular2TemplateBindings.get(dropdown)) &&
            checkReceivers()
    }
}

private const val KIT = "@taiga-ui/kit"
private const val CORE = "@taiga-ui/core"

private fun XmlTag.isPlainDropdown(): Boolean =
    attributes.map { it.bindingName() }.sorted() == listOf("*tuiTextfieldDropdown", "[items]") &&
        subTags.isEmpty()

private fun XmlTag.hasStaticSelect(): Boolean =
    attributes.any { it.bindingName() == "tuiSelect" && it.value.isNullOrBlank() } &&
        attributes.none { it.bindingName().startsWith("*") }

internal fun XmlTag.matchesTaiga469(
    packageName: String,
    symbol: String,
    bindings: Angular2TemplateBindings? = null,
    requiredInput: String? = null,
    checkNameSources: Boolean = false,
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
    val directives = provider.matched.filter(scope::contains)
    val receiver = directives.singleOrNull { it.getName() == symbol } ?: return false
    val knownSources = !checkNameSources || directives.all { it.sourceElement.isKnownNameSource() }
    return knownSources &&
        receiver.sourceElement.isVerifiedPackage(packageName) &&
        (requiredInput == null || receiver.inputs.any { it.name == requiredInput && it.required })
}

// A directive matching the same selector can supply an accessible name through host bindings.
private fun PsiElement.isKnownNameSource(): Boolean =
    when (val pkg = taigaPackageName()) {
        CORE, KIT -> isVerifiedPackage(pkg)
        else ->
            containingFile
                ?.originalFile
                ?.virtualFile
                ?.path
                ?.contains("/node_modules/@angular/forms/") == true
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
