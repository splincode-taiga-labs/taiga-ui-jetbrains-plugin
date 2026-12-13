package org.taigaui.designtokens.diagnostics

import com.intellij.codeInsight.daemon.HighlightDisplayKey
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.lang.javascript.evaluation.JSTypeEvaluationLocationProvider
import com.intellij.openapi.progress.ProgressManager
import com.intellij.profile.codeInspection.InspectionProjectProfileManager
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.XmlElementVisitor
import com.intellij.psi.xml.XmlTag
import org.taigaui.designtokens.documentation.bindingName

class TaigaIconButtonNameInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : XmlElementVisitor() {
            override fun visitXmlTag(tag: XmlTag) {
                if (tag.name != "button") return
                val marker = tag.getAttribute("tuiIconButton") ?: return
                ProgressManager.checkCanceled()
                if (tag.isUnnamedIconButton()) {
                    holder.registerProblem(
                        marker,
                        "Taiga UI icon button has no accessible name. Describe the action with aria-label.",
                    )
                }
            }
        }
}

class TaigaSelectNameInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : XmlElementVisitor() {
            override fun visitXmlTag(tag: XmlTag) {
                if (tag.name != "input") return
                val marker = tag.getAttribute("tuiSelect") ?: return
                ProgressManager.checkCanceled()
                if (tag.isUnnamedSelect() && !(isOnTheFly && tag.nativeLabelInspectionEnabled())) {
                    holder.registerProblem(
                        marker,
                        "Taiga UI Select has no accessible name. Associate a label or use aria-labelledby.",
                    )
                }
            }
        }
}

private fun XmlTag.isUnnamedIconButton(): Boolean {
    val icon = getAttributeValue("iconStart").orEmpty()
    if (!icon.startsWith("@tui.") || icon.contains("{{")) return false
    // Angular interpolations can be separate PSI nodes missing from XmlTagValue.text.
    val body = text.substringAfter('>').removeSuffix("</button>")
    return body.isBlank() &&
        hasOnlyAttributes(BUTTON_ATTRIBUTES) &&
        !insideLabel() &&
        JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(containingFile) {
            matchesTaiga469("@taiga-ui/core", "TuiButton", checkNameSources = true)
        }
}

private fun XmlTag.isUnnamedSelect(): Boolean {
    val field = parentTag ?: return false
    val plain =
        field.name == "tui-textfield" &&
            field.hasOnlyAttributes(FIELD_ATTRIBUTES) &&
            field.subTags.all { it == this || it.name == "tui-data-list-wrapper" }
    return plain &&
        hasOnlyAttributes(SELECT_ATTRIBUTES) &&
        !insideLabel() &&
        JSTypeEvaluationLocationProvider.withTypeEvaluationLocation(containingFile) {
            matchesTaiga469("@taiga-ui/kit", "TuiSelectDirective", checkNameSources = true) &&
                field.matchesTaiga469("@taiga-ui/core", "TuiTextfieldComponent", checkNameSources = true)
        }
}

// An id may be targeted by a label outside this template. Unknown directives can set host attributes.
private fun XmlTag.hasOnlyAttributes(allowed: Set<String>): Boolean = attributes.all { it.bindingName() in allowed }

private fun XmlTag.insideLabel(): Boolean = generateSequence(parentTag) { it.parentTag }.any { it.name == "label" }

private fun XmlTag.nativeLabelInspectionEnabled(): Boolean {
    val key = HighlightDisplayKey.find("HtmlFormInputWithoutLabel") ?: return false
    return InspectionProjectProfileManager
        .getInstance(project)
        .currentProfile
        .isToolEnabled(key, this)
}

private val BUTTON_ATTRIBUTES = setOf("tuiIconButton", "iconStart", "size", "type", "(click)")
private val SELECT_ATTRIBUTES = setOf("tuiSelect", "[formControl]", "formControlName", "[(ngModel)]")
private val FIELD_ATTRIBUTES = setOf("tuiChevron", "size")
