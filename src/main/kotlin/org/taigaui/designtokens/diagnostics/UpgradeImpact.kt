package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import org.taigaui.designtokens.completion.verifiedSelectContract
import org.taigaui.designtokens.project.requireTaigaIndexes
import org.taigaui.designtokens.releases.TaigaReleaseVersion
import java.nio.file.Path

internal data class UpgradeImpact(
    val installed: String,
    val target: String,
    val verifiedTarget: Boolean,
) {
    fun bindings(
        file: PsiFile,
        relative: String,
        limit: Int,
        indicator: ProgressIndicator,
    ): List<TaigaDoctorFinding> {
        if (file.virtualFile?.extension != "html") return emptyList()
        val findings = mutableListOf<TaigaDoctorFinding>()
        PsiTreeUtil.processElements(file) { element ->
            indicator.checkCanceled()
            if (element is XmlTag && element.name in SELECT_LISTS) {
                binding(element, relative)?.let(findings::add)
            }
            findings.size < limit
        }
        return findings
    }

    private fun binding(
        tag: XmlTag,
        relative: String,
    ): TaigaDoctorFinding? {
        val marker = tag.getAttribute("*tuiTextfieldDropdown")
        if (marker == null || !tag.isInstalledList(installed)) return null
        val message =
            if (verifiedTarget) {
                "Installed $installed uses *tuiTextfieldDropdown. The $target Select bundle uses *tuiDropdown. " +
                    "Check the dropdown and selected value after running the official migration."
            } else {
                "Review *tuiTextfieldDropdown on Select from $installed. Target $target declarations are unverified."
            }
        val document = tag.containingFile.viewProvider.document
        return TaigaDoctorFinding(
            relative,
            document?.getLineNumber(marker.textOffset)?.plus(1),
            "TaigaSelectDropdownUpgrade",
            message,
            confirmedChange = verifiedTarget,
        )
    }
}

private fun XmlTag.isInstalledList(installed: String): Boolean {
    val select = verifiedSelect() ?: return false
    val matches =
        if (name == "tui-data-list") {
            receiverPackage("@taiga-ui/core", "TuiDataListComponent") == select.core
        } else {
            receiverPackage("@taiga-ui/kit", "TuiDataListWrapperComponent") == select.kit
        }
    return select.version == installed && select.requiresNew && matches
}

private val SELECT_LISTS = setOf("tui-data-list", "tui-data-list-wrapper")

internal fun Project.upgradeImpact(
    source: Path,
    targetVersion: String,
    targetSource: VirtualFile?,
): UpgradeImpact {
    val target = TaigaReleaseVersion.parse(targetVersion)
    check(target?.major == 5 && target.stable && target.tag == "v$targetVersion") {
        "Specify a stable targetVersion such as 5.36.0."
    }
    val report = TaigaProjectDoctor().inspect(source)
    val version = report.packages.singleOrNull { it.name == "@taiga-ui/core" }?.version
    check(version != null && TaigaReleaseVersion.parse(version)?.major == 4) {
        "Select a source with an installed Taiga UI 4 core package."
    }
    val verified = targetSource != null && targetSource.extension == "ts" && verifiesTarget(targetSource, targetVersion)
    return UpgradeImpact(version, targetVersion, verified)
}

private fun Project.verifiesTarget(
    source: VirtualFile,
    version: String,
): Boolean =
    ReadAction
        .nonBlocking<Boolean> {
            ProgressManager.checkCanceled()
            requireTaigaIndexes()
            val file = PsiManager.getInstance(this).findFile(source)
            val target = file?.verifiedSelectContract()
            target?.version == version && !target.requiresNew
        }.withDocumentsCommitted(this)
        .expireWith(this)
        .executeSynchronously()
