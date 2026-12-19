package org.taigaui.designtokens.imports

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.lang.ecmascript6.psi.ES6ImportDeclaration
import com.intellij.lang.ecmascript6.psi.ES6ImportExportDeclaration.ImportExportPrefixKind
import com.intellij.lang.ecmascript6.psi.ES6ImportExportSpecifier.ImportExportSpecifierKind
import com.intellij.lang.ecmascript6.psi.ES6ImportSpecifier
import com.intellij.lang.ecmascript6.psi.impl.ES6ImportPsiUtil
import com.intellij.lang.javascript.psi.JSFile
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.util.PsiTreeUtil
import org.taigaui.designtokens.packageinfo.PackageJsonReader

class TaigaImportInspection : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
    ): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitFile(file: PsiFile) {
                findTaigaImportMoves(file).forEach { move ->
                    holder.registerProblem(
                        move.specifier,
                        "'${move.symbol}' is exported by '${move.targetPackage}' instead of '${move.currentPackage}'",
                        MoveTaigaImportQuickFix(move.specifier, move.targetPackage),
                    )
                }
            }
        }
}

internal data class TaigaImportMove(
    val specifier: ES6ImportSpecifier,
    val symbol: String,
    val currentPackage: String,
    val targetPackage: String,
)

internal fun findTaigaImportMoves(file: PsiFile): List<TaigaImportMove> {
    val declarations = (file as? JSFile)?.taigaImports().orEmpty()
    if (declarations.isEmpty()) return emptyList()

    val packages =
        file.originalFile.virtualFile
            ?.installedTaigaPackages()
            .orEmpty()

    return declarations
        .takeIf { packages.size >= 2 }
        .orEmpty()
        .flatMap { declaration ->
            val packageName = declaration.taigaPackageName
            val root = packages[packageName]

            if (packageName != null && root != null && declaration.resolvesWithin(root)) {
                declaration.importSpecifiers.mapNotNull { specifier -> specifier.findMove(packageName, packages) }
            } else {
                emptyList()
            }
        }
}

private fun ES6ImportSpecifier.findMove(
    packageName: String,
    packages: Map<String, VirtualFile>,
): TaigaImportMove? {
    ProgressManager.checkCanceled()
    val symbol =
        referenceName?.takeIf { name ->
            IDENTIFIER.matches(name) && !isDefault && !hasResolution()
        } ?: return null
    return uniqueReplacement(symbol, packageName, packages)?.let { target ->
        TaigaImportMove(this, symbol, packageName, target)
    }
}

internal val ES6ImportDeclaration.taigaPackageName: String?
    get() = ES6ImportPsiUtil.getUnquotedFromClauseText(this)

internal fun JSFile.taigaImports(): List<ES6ImportDeclaration> =
    statements.filterIsInstance<ES6ImportDeclaration>().filter { declaration ->
        declaration.taigaPackageName?.let(TAIGA_PACKAGE::matches) == true &&
            declaration.withClause == null &&
            declaration.importExportPrefixKind in IMPORT_PREFIXES &&
            declaration.importSpecifiers.isNotEmpty() &&
            !PsiTreeUtil.hasErrorElements(declaration)
    }

private fun ES6ImportSpecifier.uniqueReplacement(
    symbol: String,
    currentPackage: String,
    packages: Map<String, VirtualFile>,
): String? {
    val file = containingFile
    val prefix = if (isTypeOnly()) "import type" else "import"
    // Give every probe its own local name and keep the original file's module resolution context.
    val probes =
        packages.keys
            .filter { name -> name != currentPackage }
            .mapIndexed { index, name -> "$prefix {$symbol as __TaigaImportProbe$index} from '$name';" }
            .joinToString("\n")
    val probeFile = PsiFileFactory.getInstance(project).createFileFromText(probes, file) as? JSFile ?: return null
    (probeFile as? PsiFileImpl)?.setOriginalFile(file.originalFile)

    return probeFile
        .taigaImports()
        .asSequence()
        .filter { probe ->
            ProgressManager.checkCanceled()
            val root = packages[probe.taigaPackageName]
            root != null && probe.resolvesWithin(root) && probe.importSpecifiers.singleOrNull()?.hasResolution() == true
        }.take(2)
        .singleOrNull()
        ?.taigaPackageName
}

internal fun ES6ImportSpecifier.isTypeOnly(): Boolean =
    declaration?.importExportPrefixKind == ImportExportPrefixKind.IMPORT_TYPE ||
        specifierKind == ImportExportSpecifierKind.IMPORT_TYPE

internal data class TaigaImportTarget(
    val symbol: String,
    val packageName: String,
)

internal fun PsiFile.verifyTaigaExports(candidates: Collection<TaigaImportTarget>): Set<TaigaImportTarget> {
    val packages = originalFile.virtualFile?.installedTaigaPackages().orEmpty()
    if (this !is JSFile) return verifyInstalledExports(candidates, packages)

    // Prefer the app's physical import. A synthetic PSI file may lack the app's module context.
    val confirmed =
        taigaImports().flatMapTo(mutableSetOf<TaigaImportTarget>()) { declaration ->
            val name = declaration.taigaPackageName ?: return@flatMapTo emptyList()
            val root = packages[name] ?: return@flatMapTo emptyList()
            val targets = candidates.filter { it.packageName == name }
            if (targets.isEmpty() || !declaration.resolvesWithin(root)) return@flatMapTo emptyList()

            declaration.importSpecifiers.mapNotNull { specifier ->
                ProgressManager.checkCanceled()
                if (specifier.isDefault || specifier.isTypeOnly()) return@mapNotNull null
                targets.firstOrNull { it.symbol == specifier.referenceName }?.takeIf { specifier.hasResolution() }
            }
        }
    return confirmed + verifyInstalledExports(candidates - confirmed, packages)
}

internal fun PsiFile.verifyInstalledExports(
    candidates: Collection<TaigaImportTarget>,
    packages: Map<String, VirtualFile>,
): Set<TaigaImportTarget> {
    val targets = candidates.filter { it.packageName in packages && IDENTIFIER.matches(it.symbol) }
    if (targets.isEmpty()) return emptySet()

    val probes =
        targets
            .mapIndexed { index, target ->
                "import {${target.symbol} as __TaigaImportProbe$index} from '${target.packageName}';"
            }.joinToString("\n")
    val factory = PsiFileFactory.getInstance(project)
    val probeFile =
        if (this is JSFile) {
            factory.createFileFromText(probes, this)
        } else {
            val name = "taiga-mcp-probe.ts"
            factory.createFileFromText(name, FileTypeManager.getInstance().getFileTypeByFileName(name), probes)
        }
    // Resolve imports as if they appeared in the requested app file, including its tsconfig and package scope.
    (probeFile as? PsiFileImpl)?.setOriginalFile(originalFile)
    val declarations = (probeFile as? JSFile)?.statements?.filterIsInstance<ES6ImportDeclaration>().orEmpty()
    return if (declarations.size == targets.size) {
        targets.zip(declarations).mapNotNullTo(mutableSetOf()) { (target, declaration) ->
            ProgressManager.checkCanceled()
            val root = packages.getValue(target.packageName)
            val resolved = declaration.importSpecifiers.singleOrNull()?.hasResolution() == true
            target.takeIf {
                resolved && declaration.taigaPackageName == target.packageName && declaration.resolvesWithin(root)
            }
        }
    } else {
        emptySet()
    }
}

private fun ES6ImportSpecifier.hasResolution(): Boolean =
    multiResolve(false).any { result -> result.isValidResult && result.element != null }

private fun ES6ImportDeclaration.resolvesWithin(root: VirtualFile): Boolean {
    val resolved = fromClause?.resolveReferencedElements().orEmpty()
    val canonicalRoot = root.canonicalFile ?: root

    return resolved.isNotEmpty() &&
        resolved.all { element ->
            val file = (element as? PsiFileSystemItem)?.virtualFile ?: element.containingFile?.virtualFile
            file != null && VfsUtilCore.isAncestor(canonicalRoot, file.canonicalFile ?: file, false)
        }
}

// Node chooses the nearest installation of each package independently, including hoisted siblings.
private fun VirtualFile.installedTaigaPackages(): Map<String, VirtualFile> =
    buildMap {
        val reader = PackageJsonReader()
        val seen = mutableSetOf<String>()
        generateSequence(parent) { directory -> directory.parent }.forEach { directory ->
            directory.findFileByRelativePath("node_modules/@taiga-ui")?.children?.forEach { root ->
                ProgressManager.checkCanceled()
                val name = "@taiga-ui/${root.name}"
                if (root.isDirectory && TAIGA_PACKAGE.matches(name) && seen.add(name)) {
                    // A nearer alias shadows the hoisted package, but cannot prove a canonical import.
                    val manifest = root.findChild("package.json")
                    val metadata =
                        manifest
                            ?.takeIf { it.isInLocalFileSystem }
                            ?.let { reader.readMetadata(it.toNioPath()) }
                    if (metadata?.name == name) put(name, root)
                }
            }
        }
    }

private val TAIGA_PACKAGE = Regex("@taiga-ui/[a-z0-9][a-z0-9-]*")
private val IDENTIFIER = Regex("[A-Za-z_$][A-Za-z0-9_$]*")
private val IMPORT_PREFIXES = setOf(ImportExportPrefixKind.IMPORT, ImportExportPrefixKind.IMPORT_TYPE)
