package org.taigaui.designtokens.diagnostics

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.lang.javascript.evaluation.JSTypeEvaluationLocationProvider
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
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
                val contract = tag.verifiedSelect() ?: return
                if (!contract.v5 && tag.taigaContract(KIT, "TuiDataListWrapperComponent") == contract) {
                    holder.registerProblem(
                        dropdown,
                        "Taiga UI ${contract.version} Select uses legacy options. Add new " +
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
                if (tag.attributes.size != 1) return
                ProgressManager.checkCanceled()
                val contract = tag.verifiedSelect() ?: return
                if (tag.taigaContract(CORE, "TuiDataListComponent") != contract) return
                val buttons = tag.subTags
                val missing = buttons.filter { it.isPlainOption(contract.attributes) }
                if (missing.isEmpty()) return
                val example = buttons.firstOrNull { it.isPlainOption(contract.boundAttributes) } ?: return
                if (example.taigaContract(CORE, "TuiOptionWithValue", valueRequired = !contract.v5) != contract) return
                missing.forEach { it.checkOptionValue(holder, contract) }
            }
        }
}

private fun XmlTag.checkOptionValue(
    holder: ProblemsHolder,
    contract: SelectContract,
) {
    val option = getAttribute("tuiOption") ?: return
    if (taigaContract(CORE, contract.option) == contract) {
        holder.registerProblem(
            option,
            "Taiga UI ${contract.version} Select cannot select this option. Bind [value] to the item " +
                "to activate TuiOptionWithValue.",
        )
    }
}

internal enum class SelectContract(
    val version: String,
    val v5: Boolean = false,
) {
    ORIGINAL("4.69.0"),
    V4("4.112.0"),
    V5("5.36.0", v5 = true),
    ;

    val attributes = if (v5) setOf("tuiOption") else setOf("tuiOption", "new")
    val boundAttributes = attributes + "[value]"
    val option = if (v5) "TuiOption" else "TuiOptionNew"
    val dropdown = if (v5) "TuiDropdownContent" else "TuiTextfieldDropdownDirective"
}

private fun XmlTag.isPlainOption(expected: Set<String>): Boolean =
    name == "button" &&
        attributes.size == expected.size &&
        attributes.map { it.bindingName() }.toSet() == expected &&
        subTags.isEmpty()

@Suppress("ReturnCount")
private fun XmlTag.verifiedSelect(): SelectContract? {
    val dropdown = getAttribute("*tuiTextfieldDropdown") ?: getAttribute("*tuiDropdown") ?: return null
    val field = parentTag ?: return null
    if (!dropdown.value.isNullOrBlank() || field.name != "tui-textfield" || field.subTags.size != 2) return null
    val input = field.subTags.singleOrNull { it.name == "input" } ?: return null
    if (!input.hasStaticSelect() || !isCommittedTemplate()) return null
    val contract = input.selectContract(field) ?: return null
    if (contract.v5 != (dropdown.bindingName() == "*tuiDropdown")) return null
    return contract.takeIf { taigaContract(CORE, it.dropdown, Angular2TemplateBindings.get(dropdown)) == it }
}

private fun XmlTag.isCommittedTemplate(): Boolean {
    val documents = PsiDocumentManager.getInstance(project)
    val document = documents.getCachedDocument(containingFile) ?: return true
    return documents.isCommitted(document)
}

internal fun XmlTag.selectContract(
    field: XmlTag,
    checkNameSources: Boolean = false,
): SelectContract? {
    val contract = taigaContract(KIT, "TuiSelectDirective", checkNameSources = checkNameSources) ?: return null
    val parent = field.taigaContract(CORE, "TuiTextfieldComponent", checkNameSources = checkNameSources)
    return contract.takeIf { parent == it }
}

private const val KIT = "@taiga-ui/kit"
private const val CORE = "@taiga-ui/core"

private fun XmlTag.isPlainDropdown(): Boolean =
    attributes.map { it.bindingName() }.sorted() == listOf("*tuiTextfieldDropdown", "[items]") &&
        subTags.isEmpty()

private fun XmlTag.hasStaticSelect(): Boolean =
    attributes.any { it.bindingName() == "tuiSelect" && it.value.isNullOrBlank() } &&
        attributes.none { it.bindingName().startsWith("*") }

internal fun XmlTag.taigaContract(
    packageName: String,
    symbol: String,
    bindings: Angular2TemplateBindings? = null,
    valueRequired: Boolean? = null,
    checkNameSources: Boolean = false,
): SelectContract? =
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
        val contract = receiver?.sourceElement?.installedContract(packageName)
        val knownSources = !checkNameSources || directives.all { it.sourceElement.isKnownNameSource(contract) }
        val value = receiver?.inputs?.singleOrNull { it.name == "value" }
        val matches = valueRequired == null || value?.required == valueRequired
        contract?.takeIf { knownSources && matches }
    }

// A directive matching the same selector can supply an accessible name through host bindings.
private fun PsiElement.isKnownNameSource(contract: SelectContract?): Boolean =
    when (val pkg = taigaPackageName()) {
        CORE, KIT -> contract != null && installedContract(pkg) == contract
        else ->
            containingFile
                ?.originalFile
                ?.virtualFile
                ?.path
                ?.contains("/node_modules/@angular/forms/") == true
    }

@Suppress("ReturnCount")
private fun PsiElement.installedContract(packageName: String): SelectContract? {
    if (taigaPackageName() != packageName) return null
    val file = containingFile.originalFile.virtualFile ?: return null
    val root =
        generateSequence(file.parent) { it.parent }
            .take(12)
            .firstOrNull { it.path.endsWith("/node_modules/$packageName") } ?: return null
    return installedSelectContract(root, packageName)
}

@Suppress("ReturnCount")
internal fun PsiElement.installedSelectContract(
    root: VirtualFile,
    packageName: String,
): SelectContract? {
    val manifest = root.findChild("package.json") ?: return null
    val json = (manager.findFile(manifest) as? JsonFile)?.topLevelValue as? JsonObject ?: return null
    if ((json.findProperty("name")?.value as? JsonStringLiteral)?.value != packageName) return null
    val version = (json.findProperty("version")?.value as? JsonStringLiteral)?.value
    return SelectContract.entries.singleOrNull { it.version == version }
}
