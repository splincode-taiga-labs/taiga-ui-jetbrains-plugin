package org.taigaui.designtokens.icons

import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiModificationTracker
import org.taigaui.designtokens.levenshteinDistance
import kotlin.math.abs

internal class ReplaceTaigaIconQuickFix(
    project: Project,
    private val original: String,
    private val replacement: String,
) : LocalQuickFix {
    private val vfsStamp = VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount
    private val psiStamp = PsiModificationTracker.getInstance(project).modificationCount

    override fun getFamilyName(): String = "Replace with $replacement"

    override fun applyFix(
        project: Project,
        descriptor: ProblemDescriptor,
    ) {
        val tag = descriptor.psiElement
        val document = PsiDocumentManager.getInstance(project).getDocument(tag.containingFile) ?: return
        val range = descriptor.textRangeInElement.shiftRight(tag.textRange.startOffset)
        val current =
            vfsStamp == VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount &&
                psiStamp == PsiModificationTracker.getInstance(project).modificationCount
        if (current && range.endOffset <= document.textLength && document.getText(range) == original) {
            document.replaceString(range.startOffset, range.endOffset, replacement)
        }
    }
}

internal fun IconCatalog.suggestions(name: String): List<String> {
    val group = name.substringBeforeLast('.') + "."
    val leaf = name.removePrefix(group)
    if (leaf.length !in 2..64) return emptyList()
    val threshold = if (leaf.length < 5) 1 else 2
    return names
        .asSequence()
        .onEach { ProgressManager.checkCanceled() }
        .filter { it != name && abs(it.length - name.length) <= threshold }
        .filter { it.startsWith(group) && SAFE_LEAF.matches(it.substring(group.length)) }
        .map { it to levenshteinDistance(leaf, it.substring(group.length)) }
        .filter { it.second <= threshold }
        .sortedWith(compareBy({ it.second }, { it.first }))
        .take(3)
        .map { it.first }
        .toList()
}

private val SAFE_LEAF = Regex("[A-Za-z0-9_-]+")
