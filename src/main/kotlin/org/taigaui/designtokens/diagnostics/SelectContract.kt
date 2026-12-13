package org.taigaui.designtokens.diagnostics

import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement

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
