package org.taigaui.designtokens.diagnostics

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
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
                val boundNew = tag.getAttribute("[attr.new]")
                if (!tag.isPlainDropdown(boundNew != null)) return
                val contract = tag.verifiedSelect() ?: return
                if (contract.requiresNew && tag.receiverPackage(KIT, "TuiDataListWrapperComponent") == contract.kit) {
                    holder.registerProblem(
                        boundNew ?: dropdown,
                        "Taiga UI ${contract.version} Select requires a static new marker " +
                            "on tui-data-list-wrapper to select an option.",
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
                if (tag.attributes.size != 1) return
                ProgressManager.checkCanceled()
                val contract = tag.verifiedSelect() ?: return
                if (tag.receiverPackage(CORE, "TuiDataListComponent") != contract.core) return
                val buttons = tag.subTags
                val missing = buttons.filter { it.isPlainOption(contract.attributes) }
                if (missing.isEmpty()) return
                val example = buttons.firstOrNull { it.isPlainOption(contract.boundAttributes) } ?: return
                val receiver = example.receiverPackage(CORE, "TuiOptionWithValue", valueRequired = contract.requiresNew)
                if (receiver != contract.core) return
                missing.forEach { it.checkOptionValue(holder, contract) }
            }
        }
}

private fun XmlTag.checkOptionValue(
    holder: ProblemsHolder,
    contract: SelectContract,
) {
    val option = getAttribute("tuiOption") ?: return
    if (receiverPackage(CORE, contract.option) == contract.core) {
        holder.registerProblem(
            option,
            "Taiga UI ${contract.version} Select cannot select this option. Bind [value] to the item " +
                "to activate TuiOptionWithValue.",
        )
    }
}

private fun XmlTag.isPlainOption(expected: Set<String>): Boolean =
    name == "button" &&
        attributes.size == expected.size &&
        attributes.map { it.bindingName() }.toSet() == expected &&
        subTags.isEmpty()

@Suppress("ReturnCount")
internal fun XmlTag.verifiedSelect(): SelectContract? {
    val dropdown = getAttribute("*tuiTextfieldDropdown") ?: getAttribute("*tuiDropdown") ?: return null
    val field = parentTag ?: return null
    if (!dropdown.value.isNullOrBlank() || field.name != "tui-textfield" || field.subTags.size != 2) return null
    val input = field.subTags.singleOrNull { it.name == "input" } ?: return null
    if (!input.hasStaticSelect() || !isCommittedTemplate()) return null
    val contract = input.selectContract(field) ?: return null
    if (contract.requiresNew != (dropdown.bindingName() == "*tuiTextfieldDropdown")) return null
    return contract.takeIf { receiverPackage(CORE, it.dropdown, Angular2TemplateBindings.get(dropdown)) == it.core }
}

private fun XmlTag.isCommittedTemplate(): Boolean {
    val documents = PsiDocumentManager.getInstance(project)
    val document = documents.getCachedDocument(containingFile) ?: return true
    return documents.isCommitted(document)
}

@Suppress("ReturnCount")
internal fun XmlTag.selectContract(
    field: XmlTag,
    checkNameSources: Boolean = false,
): SelectContract? {
    val kit = receiverPackage(KIT, "TuiSelectDirective", checkNameSources = checkNameSources) ?: return null
    val core = field.receiverPackage(CORE, "TuiTextfieldComponent", checkNameSources = checkNameSources) ?: return null
    if (!containingFile.hasSelectScope(core, kit)) return null
    return resolveSelectContract(core, kit)
}

private const val KIT = "@taiga-ui/kit"
private const val CORE = "@taiga-ui/core"

private fun XmlTag.isPlainDropdown(boundNew: Boolean): Boolean {
    val expected =
        if (boundNew) {
            listOf("*tuiTextfieldDropdown", "[attr.new]", "[items]")
        } else {
            listOf("*tuiTextfieldDropdown", "[items]")
        }
    return attributes.map { it.name }.sorted() == expected && subTags.isEmpty()
}

private fun XmlTag.hasStaticSelect(): Boolean =
    attributes.any { it.bindingName() == "tuiSelect" && it.value.isNullOrBlank() } &&
        attributes.none { it.bindingName().startsWith("*") }

internal fun XmlTag.receiverPackage(
    packageName: String,
    symbol: String,
    bindings: Angular2TemplateBindings? = null,
    valueRequired: Boolean? = null,
    checkNameSources: Boolean = false,
): InstalledControlPackage? =
    JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(containingFile) {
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
        val receiver = directives.singleOrNull { it.getName() == symbol }
        val installation = receiver?.sourceElement?.receiverInstallation(packageName)
        val knownSources = !checkNameSources || directives.all { it.sourceElement.isKnownNameSource(installation) }
        val value = receiver?.inputs?.singleOrNull { it.name == "value" }
        val matches = valueRequired == null || value?.required == valueRequired
        installation?.takeIf { knownSources && matches }
    }

// A directive matching the same selector can supply an accessible name through host bindings.
private fun PsiElement.isKnownNameSource(installation: InstalledControlPackage?): Boolean =
    when (val pkg = taigaPackageName()) {
        CORE, KIT -> installation != null && receiverInstallation(pkg)?.version == installation.version
        else ->
            containingFile
                ?.originalFile
                ?.virtualFile
                ?.path
                ?.contains("/node_modules/@angular/forms/") == true
    }

@Suppress("ReturnCount")
private fun PsiElement.receiverInstallation(packageName: String): InstalledControlPackage? {
    if (taigaPackageName() != packageName) return null
    val file = containingFile.originalFile.virtualFile ?: return null
    val root =
        generateSequence(file.parent) { it.parent }
            .take(12)
            .firstOrNull { it.path.endsWith("/node_modules/$packageName") } ?: return null
    return controlPackage(root, packageName)
}
