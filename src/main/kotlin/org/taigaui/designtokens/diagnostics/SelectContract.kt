package org.taigaui.designtokens.diagnostics

import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import org.taigaui.designtokens.releases.TaigaReleaseVersion
import java.io.IOException

internal data class InstalledControlPackage(
    val root: VirtualFile,
    val version: String,
)

internal class SelectContract(
    val core: InstalledControlPackage,
    val kit: InstalledControlPackage,
    val requiresNew: Boolean,
) {
    val version = core.version
    val attributes = if (requiresNew) setOf("tuiOption", "new") else setOf("tuiOption")
    val boundAttributes = attributes + "[value]"
    val option = if (requiresNew) "TuiOptionNew" else "TuiOption"
    val dropdown = if (requiresNew) "TuiTextfieldDropdownDirective" else "TuiDropdownContent"
}

@Suppress("ReturnCount")
internal fun PsiElement.controlPackage(
    root: VirtualFile,
    packageName: String,
): InstalledControlPackage? {
    val manifest = root.findChild("package.json") ?: return null
    val json = (manager.findFile(manifest) as? JsonFile)?.topLevelValue as? JsonObject ?: return null
    if ((json.findProperty("name")?.value as? JsonStringLiteral)?.value != packageName) return null
    val version = (json.findProperty("version")?.value as? JsonStringLiteral)?.value ?: return null
    val release = TaigaReleaseVersion.parse(version) ?: return null
    return InstalledControlPackage(root, version).takeIf { release.stable && release.major in 4..5 }
}

// Both bundles must agree. Neither the installed version nor a missing marker proves a syntax.
@Suppress("ReturnCount")
internal fun resolveSelectContract(
    core: InstalledControlPackage,
    kit: InstalledControlPackage,
): SelectContract? {
    if (core.version != kit.version) return null
    val field = declaration(core.root, FIELD_PATH, "export declare const TuiTextfield:") ?: return null
    val wrapper = declaration(kit.root, WRAPPER_PATH, "static ɵcmp:") ?: return null
    val textfield = "typeof TuiTextfieldDropdownDirective" in field
    val dropdown = "typeof TuiDropdownContent" in field
    if (textfield == dropdown || "typeof TuiTextfieldComponent" !in field) return null
    val selector = if (textfield) NEW_WRAPPER else PLAIN_WRAPPER
    if (wrapper.substringAfter('"').substringBefore('"') != selector) return null
    if ("\"alias\": \"items\"" !in wrapper || "TuiDataListWrapperComponent<" !in wrapper) return null
    return SelectContract(core, kit, requiresNew = textfield)
}

private fun declaration(
    root: VirtualFile,
    path: String,
    prefix: String,
): String? {
    ProgressManager.checkCanceled()
    val file = root.findFileByRelativePath(path)?.takeIf { it.length <= 65536 } ?: return null
    // A package replacement can reach the VFS before the previous PSI document is committed.
    return try {
        file
            .contentsToByteArray()
            .decodeToString()
            .lineSequence()
            .map(String::trim)
            .singleOrNull { it.startsWith(prefix) }
    } catch (_: IOException) {
        null
    }
}

private const val FIELD_PATH = "components/textfield/textfield.d.ts"
private const val WRAPPER_PATH = "components/data-list-wrapper/data-list-wrapper.component.d.ts"
private const val PLAIN_WRAPPER = "tui-data-list-wrapper:not([labels])"
private const val NEW_WRAPPER = "$PLAIN_WRAPPER, $PLAIN_WRAPPER[new]"
