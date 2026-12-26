package org.taigaui.designtokens.completion

import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.lang.javascript.psi.JSFile
import com.intellij.modcommand.ActionContext
import com.intellij.modcommand.ModCommand
import com.intellij.modcommand.ModCommandAction
import com.intellij.modcommand.ModUpdateFileText
import com.intellij.modcommand.Presentation
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import org.taigaui.designtokens.diagnostics.SelectContract
import org.taigaui.designtokens.diagnostics.controlPackage
import org.taigaui.designtokens.diagnostics.resolveSelectContract
import org.taigaui.designtokens.imports.TaigaImportTarget
import org.taigaui.designtokens.imports.verifyInstalledExports

internal class GenerateTaigaSelectIntention : ModCommandAction {
    override fun getFamilyName(): String = "Generate Taiga UI person Select"

    override fun getPresentation(context: ActionContext): Presentation? =
        context
            .file()
            .originalFile
            .selectTarget()
            ?.let { Presentation.of("${getFamilyName()} (${it.version})") }

    override fun perform(context: ActionContext): ModCommand {
        val file = context.file().originalFile
        val source = file.selectTarget()?.let(::selectTemplate) ?: return ModCommand.nop()
        return ModUpdateFileText(
            file.virtualFile,
            "",
            source,
            listOf(ModUpdateFileText.Fragment(0, 0, source.length)),
        )
    }
}

private val LEGACY_DROPDOWN = Regex("""\*tuiTextfieldDropdown\s+new(?=\s|/?>)""")

private val TEMPLATE by lazy {
    requireNotNull(GenerateTaigaSelectIntention::class.java.getResource("/templates/person-select.ts")).readText()
}

private fun selectTemplate(contract: SelectContract): String? {
    val marker = LEGACY_DROPDOWN.findAll(TEMPLATE).singleOrNull() ?: return null
    return if (contract.requiresNew) TEMPLATE else TEMPLATE.replaceRange(marker.range, "*tuiDropdown")
}

private const val CORE = "@taiga-ui/core"
private const val KIT = "@taiga-ui/kit"
internal val SELECT_IMPORTS =
    setOf(
        TaigaImportTarget("Component", "@angular/core"),
        TaigaImportTarget("ReactiveFormsModule", "@angular/forms"),
        TaigaImportTarget("FormControl", "@angular/forms"),
        TaigaImportTarget("TuiTextfield", CORE),
        TaigaImportTarget("TuiSelect", KIT),
        TaigaImportTarget("TuiChevron", KIT),
        TaigaImportTarget("TuiDataListWrapper", KIT),
    )

@Suppress("ReturnCount")
private fun PsiFile.selectTarget(): SelectContract? {
    if (textLength != 0 || !name.endsWith(".component.ts") || this !is JSFile) return null
    val target = virtualFile ?: return null
    if (!isWritable || !manager.isInProject(this) || !target.isAppSource(manager)) return null
    return verifiedSelectContract()
}

@Suppress("ReturnCount")
internal fun PsiFile.verifiedSelectContract(): SelectContract? {
    val roots = virtualFile?.packageRoots() ?: return null
    val core = roots.getValue(CORE)
    val kit = roots.getValue(KIT)
    val field = controlPackage(core, CORE) ?: return null
    val select = controlPackage(kit, KIT) ?: return null
    val contract = resolveSelectContract(field, select) ?: return null
    if (!core.matchesField(contract) || !kit.matchesSelect(contract)) return null
    return contract.takeIf { verifyInstalledExports(SELECT_IMPORTS, roots) == SELECT_IMPORTS }
}

private fun VirtualFile.ancestors(): Sequence<VirtualFile> = generateSequence(parent) { it.parent }.take(24)

internal fun VirtualFile.packageRoots(): Map<String, VirtualFile>? {
    val roots = mutableMapOf<String, VirtualFile>()
    for (pkg in SELECT_IMPORTS.map { it.packageName }.distinct()) {
        ProgressManager.checkCanceled()
        val root = ancestors().firstNotNullOfOrNull { it.findFileByRelativePath("node_modules/$pkg") }
        roots[pkg] = root ?: return null
    }
    return roots
}

@Suppress("ReturnCount")
private fun VirtualFile.isAppSource(manager: PsiManager): Boolean {
    val app = ancestors().firstOrNull { it.name == "app" && it.parent?.name == "src" } ?: return false
    val root = app.parent?.parent ?: return false
    val config = root.findChild("project.json") ?: root.findChild("angular.json") ?: return false
    val json = (manager.findFile(config) as? JsonFile)?.topLevelValue as? JsonObject ?: return false
    val projects = json.findProperty("projects")?.value as? JsonObject
    val appConfig = projects?.propertyList?.singleOrNull()?.value as? JsonObject ?: json
    return (appConfig.findProperty("projectType")?.value as? JsonStringLiteral)?.value == "application"
}

private fun VirtualFile.matchesField(contract: SelectContract): Boolean {
    val dropdown =
        if (contract.requiresNew) {
            declares("components/textfield/textfield-dropdown.directive", "ng-template[tuiTextfieldDropdown]")
        } else {
            declares("portals/dropdown/dropdown-content.directive", "ng-template[tuiDropdown]")
        }
    return dropdown &&
        declares("components/textfield/textfield.component", "tui-textfield:not([multi])")
}

private fun VirtualFile.matchesSelect(contract: SelectContract): Boolean {
    val wrapper = "components/data-list-wrapper/data-list-wrapper"
    val bundle = if (contract.requiresNew) "$wrapper.module" else wrapper
    return declares("components/select/select", "typeof TuiSelectDirective") &&
        declares("components/select/select.directive", "input[tuiSelect]") &&
        declares("directives/chevron/chevron.directive", "[tuiChevron]") &&
        declares(bundle, "typeof TuiDataListWrapperComponent")
}

private fun VirtualFile.declares(
    path: String,
    marker: String,
): Boolean {
    ProgressManager.checkCanceled()
    val file = findFileByRelativePath("$path.d.ts") ?: return false
    val text = if (file.length <= 65536) file.contentsToByteArray().decodeToString() else ""
    return marker in text
}
