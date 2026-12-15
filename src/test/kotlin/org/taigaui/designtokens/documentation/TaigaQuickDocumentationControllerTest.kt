package org.taigaui.designtokens.documentation

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.impl.computeDocumentationBlocking
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBTextField
import com.intellij.ui.popup.AbstractPopup
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.Job
import org.taigaui.designtokens.diagnostics.assertReleased
import java.awt.Dimension
import java.awt.Point
import java.lang.ref.WeakReference
import java.nio.file.Files
import javax.swing.JButton

class TaigaQuickDocumentationControllerTest : TaigaQuickDocumentationControllerTestCase() {
    fun testLeakClosedDocumentationEditors() {
        val probes = closeCardWithEditors()
        UIUtil.dispatchAllInvocationEvents()
        assertReleased(controller, "Closed binding and template editors", probes)
    }

    fun testClosedCardActionsCannotEditReopenedCard() {
        val text = "<button tuiButton size=\"m\">Save</button>"
        open(text, "size")
        val closed = actions()
        val applyValue = requireNotNull(closed.applyValue)
        val applyTemplate = requireNotNull(closed.applyTemplateEdit)
        val edit = TaigaDocumentationTemplateEdit(TaigaTemplateEditKind.ADD_REQUIRED, "size")
        button("Close").doClick()
        assertNull(panelOrNull())
        assertEquals(STALE_DOCUMENTATION_MESSAGE, applyValue("l"))
        assertEquals(STALE_DOCUMENTATION_MESSAGE, applyTemplate(edit))

        controller.showFromCaret(myFixture.editor)
        await("reopened card") { panelOrNull() != null }
        assertNotNull(actions().applyValue)
        assertNotNull(actions().applyTemplateEdit)
        assertEquals(STALE_DOCUMENTATION_MESSAGE, applyValue("l"))
        assertEquals(STALE_DOCUMENTATION_MESSAGE, applyTemplate(edit))
        assertEquals(text, myFixture.editor.document.text)
    }

    private fun closeCardWithEditors(): List<WeakReference<*>> {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        val actions = documentationField<TaigaDocumentationCodeActions>(controller, "codeActions")
        val editors = documentationField<TaigaDocumentationCardEditors>(actions, "editors")
        val binding = WeakReference(requireNotNull(editors.binding))
        val template = WeakReference(requireNotNull(editors.template))
        button("Close").doClick()
        assertNull(panelOrNull())
        return listOf(binding, template)
    }

    fun testRequiredInputReturnsFocusAndCaretAfterAutomaticRefreshAndOneUndo() {
        open("<button tuiButton>Save</button>", "tuiButton")
        val before = panel()
        button("Add [size]").doClick()
        val text = myFixture.editor.document.text
        val expression = text.indexOf("\"\"") + 1
        assertTrue(expression > 0)
        assertEquals(expression, myFixture.editor.caretModel.offset)
        assertSame(myFixture.editor.contentComponent, focus.requests.last())
        await("automatic required-input refresh") { panelOrNull()?.let { it !== before } == true }
        assertEquals(expression, myFixture.editor.caretModel.offset)
        assertSame(myFixture.editor.contentComponent, focus.requests.last())
        assertTrue("Automatic refresh must focus the editor twice", focus.requests.size >= 2)
        val refreshedPopup = shown.last() as AbstractPopup
        assertFalse("Automatic refresh must not request popup focus", refreshedPopup.shouldRequestFocus())
        assertEquals("<button tuiButton [size]=\"\">Save</button>", myFixture.editor.document.text)
        UndoManager
            .getInstance(project)
            .undo(TextEditorProvider.getInstance().getTextEditor(myFixture.editor))
        assertEquals("<button tuiButton>Save</button>", myFixture.editor.document.text)
    }

    fun testImmediateTypingDuringAutomaticRefreshKeepsTheNewExpression() {
        open("<button tuiButton>Save</button>", "tuiButton")
        val before = panel()
        var job: Job? = null
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            button("Add [size]").doClick()
            job = documentationField(controller, "resolutionJob")
            myFixture.type("flag")
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            assertSame(myFixture.editor.contentComponent, focus.requests.last())
        }
        await("refresh after immediate typing") { requireNotNull(job).isCompleted }
        assertNotSame(before, panel())
        assertTrue(requireNotNull(view().resolved.templateElement).text.contains("[size]=\"flag\""))
        assertEquals("<button tuiButton [size]=\"flag\">Save</button>", myFixture.editor.document.text)
        assertEquals(
            myFixture.editor.document.text
                .indexOf("flag") + 4,
            myFixture.editor.caretModel.offset,
        )
    }

    fun testF5RebasesBrowsedMemberHistoryQuerySelectionAndPinnedGeometry() {
        val declarations = document("node_modules/@taiga-ui/core/index.d.ts")
        val longType = (1..60).joinToString(" | ") { "'choice$it'" }
        WriteCommandAction.runWriteCommandAction(project) {
            declarations.setText(declarations.text.replace("newSize: string", "newSize: $longType"))
        }
        open("<button tuiButton size=\"m\">Save</button>", "tuiButton")
        button("Pin").doClick()
        actions().openOwner?.invoke(view().resolved as TaigaResolvedDocumentation.Entity)
        descendants(panel())
            .filterIsInstance<JBTextField>()
            .single()
            .text = "Size"
        val list = descendants(panel()).filterIsInstance<JBList<*>>().single()
        list.selectedIndex =
            (0 until list.model.size).first {
                (list.model.getElementAt(it) as TaigaDocumentationApiRow).key == "INPUT:newSize"
            }
        activate(list, "ENTER")
        val initialMember = view().resolved as TaigaResolvedDocumentation.Member
        assertEquals("newSize", initialMember.property.name)
        assertTrue(initialMember.typeText.orEmpty().contains("choice1"))
        // A resized card must remain scrollable even when its summary becomes shorter.
        val size = Dimension(570, panel().preferredSize.height - 80)
        val location = Point(180, 120)
        val popup = documentationField<JBPopup>(controller, "popup")
        setField(controller, "popup", documentationPopupWithGeometry(popup, size, location))
        panel().size = size
        layoutDocumentation(panel())
        panel().restoreScrollPosition(Point(0, 40))
        await("scrolled member") { panel().scrollPosition.y > 0 }
        val scrollPosition = panel().scrollPosition
        WriteCommandAction.runWriteCommandAction(project) {
            declarations.setText(declarations.text.replace("'choice1'", "'changed1'"))
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val before = panel()
        activate(before, "F5")
        await("refreshed browsed member") { panelOrNull()?.let { it !== before } == true }
        val refreshed = view().resolved as TaigaResolvedDocumentation.Member
        assertEquals("newSize", refreshed.property.name)
        assertTrue("Refreshed type: ${refreshed.typeText}", refreshed.typeText.orEmpty().contains("changed1"))
        assertEquals(scrollPosition, panel().scrollPosition)
        assertEquals(size, documentationField<Dimension>(controller, "pinnedSize"))
        assertEquals(location, documentationField<Point>(controller, "pinnedLocation"))
        assertEquals(size, documentationField<JBPopup>(controller, "popup").size)
        assertEquals(
            location,
            documentationField<Point>(documentationField<JBPopup>(controller, "popup"), "myForcedLocation"),
        )
        activate(panel(), "alt LEFT")
        assertTrue(view().fullApi)
        assertEquals(
            "Size",
            descendants(panel())
                .filterIsInstance<JBTextField>()
                .single()
                .text,
        )
        val selected =
            descendants(panel())
                .filterIsInstance<JBList<*>>()
                .single()
                .selectedValue as TaigaDocumentationApiRow
        assertEquals("INPUT:newSize", selected.key)
        assertTrue(
            selected.property.documentedType
                .orEmpty()
                .contains("changed1"),
        )
        activate(panel(), "alt LEFT")
        assertFalse(view().fullApi)
        assertTrue((view().resolved as TaigaResolvedDocumentation.Entity).entity.inputs.any { it.name == "newSize" })
    }

    fun testRepeatedF5WhileIndexingKeepsOneRefreshAndEscapeCancelsIt() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        button("Pin").doClick()
        var job: Job? = null
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            activate(panel(), "F5")
            job = documentationField(controller, "resolutionJob")
            assertTrue(labelText(panel()).contains("Waiting for indexing"))
            assertFalse(button("Refresh").isEnabled)
            activate(panel(), "F5")
            assertSame(job, documentationField<Job>(controller, "resolutionJob"))
            activate(panel(), "ESCAPE")
        }
        assertDismissed(requireNotNull(job))
    }

    fun testCloseDuringIndexingCannotPublishALateCard() {
        configure("<button tuiButton>Save</button>", "tuiButton")
        var job: Job? = null
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            controller.showFromCaret(myFixture.editor)
            job = documentationField(controller, "resolutionJob")
            assertTrue(labelText(statusPanel()).contains("Waiting for indexing"))
            statusPanel().closeButton.doClick()
        }
        assertDismissed(requireNotNull(job))
    }

    fun testEditorReleaseDuringIndexingCannotPublishALateCard() {
        configure("<button tuiButton>Save</button>", "tuiButton")
        val editor = EditorFactory.getInstance().createEditor(myFixture.editor.document, project)
        var job: Job? = null
        try {
            editor.caretModel.moveToOffset(myFixture.editor.caretModel.offset)
            DumbModeTestUtils.runInDumbModeSynchronously(project) {
                controller.showFromCaret(editor)
                job = documentationField(controller, "resolutionJob")
                EditorFactory.getInstance().releaseEditor(editor)
            }
            assertDismissed(requireNotNull(job))
        } finally {
            if (!editor.isDisposed) EditorFactory.getInstance().releaseEditor(editor)
        }
    }

    fun testUnavailableTargetKeepsStatusUntilEscape() {
        configure("<button tuiUnimported>Save</button>", "tuiUnimported")
        controller.showFromCaret(myFixture.editor)
        await("unavailable target") { labelText(statusPanel()).contains("No installed Taiga UI API") }
        assertNull(panelOrNull())
        val fixes = descendants(statusPanel()).filterIsInstance<JButton>().first { it.text == "Angular quick fixes" }
        assertTrue(fixes.isVisible)
        activate(statusPanel(), "ESCAPE")
        assertNull(documentationField<TaigaDocumentationStatusPanel?>(status(), "panel"))
        assertNull(documentationField<Any?>(controller, "pendingKey"))
    }

    fun testUnavailableImportHelpInvokesNativeActionAtTheTrackedSourceTarget() {
        val text =
            TaigaDocumentationAngularFixture.CONSUMER.replace(
                "templateUrl: './component.html'",
                "template: `<button tuiUnimported>First</button>`",
            ) +
                """
                @Component({selector: 'second', standalone: true, imports: [TuiButton],
                    template: `<button tuiButton>Second</button>`})
                export class SecondComponent {}
                """.trimIndent()
        val file = myFixture.tempDirFixture.createFile("src/inline.ts", text)
        myFixture.configureFromExistingVirtualFile(file)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(text.indexOf("tuiUnimported") + 1)
        val originalOffset = myFixture.editor.caretModel.offset
        controller.showFromCaret(myFixture.editor)
        await("unavailable target") { labelText(statusPanel()).contains("No installed Taiga UI API") }
        val marker = documentationField<RangeMarker>(status(), "target")
        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.insertString(0, "// prefix\n")
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val trackedOffset = originalOffset + "// prefix\n".length
        myFixture.editor.caretModel.moveToOffset(
            myFixture.editor.document.text
                .lastIndexOf("tuiButton") + 1,
        )
        val manager = ActionManager.getInstance()
        val original = requireNotNull(manager.getAction("ShowIntentionActions"))
        var invokedEditor: Editor? = null
        var invokedOffset: Int? = null
        manager.replaceAction(
            "ShowIntentionActions",
            object : DumbAwareAction() {
                override fun actionPerformed(event: AnActionEvent) {
                    invokedEditor = event.getData(CommonDataKeys.EDITOR)
                    invokedOffset = invokedEditor?.caretModel?.offset
                }
            },
        )
        try {
            descendants(statusPanel())
                .filterIsInstance<JButton>()
                .first { it.text == "Angular quick fixes" }
                .doClick()
            await("native Angular context action") { invokedOffset != null }
            assertSame(myFixture.editor, invokedEditor)
            assertEquals(trackedOffset, invokedOffset)
            assertSame(myFixture.editor.contentComponent, focus.requests.last())
            assertFalse(marker.isValid)
            assertNull(documentationField<Editor?>(status(), "editor"))
            assertNull(panelOrNull())
        } finally {
            manager.replaceAction("ShowIntentionActions", original)
        }
    }

    fun testDeletedUnavailableTargetCannotDispatchImportHelpAtANeighbor() {
        configure("<button tuiUnimported>First</button>\n<button tuiButton>Second</button>", "tuiUnimported")
        controller.showFromCaret(myFixture.editor)
        await("unavailable target") { labelText(statusPanel()).contains("No installed Taiga UI API") }
        val marker = documentationField<RangeMarker>(status(), "target")
        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.deleteString(0, "<button tuiUnimported>First</button>\n".length)
        }
        assertFalse(marker.isValid)
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.textLength)
        val focusRequests = focus.requests.size
        val caret = myFixture.editor.caretModel.offset
        descendants(statusPanel())
            .filterIsInstance<JButton>()
            .first { it.text == "Angular quick fixes" }
            .doClick()
        UIUtil.dispatchAllInvocationEvents()
        assertEquals(caret, myFixture.editor.caretModel.offset)
        assertEquals(focusRequests, focus.requests.size)
        assertNull(documentationField<Editor?>(status(), "editor"))
    }

    fun testChangedImportsDisableButtonsAndRejectPreviouslyCapturedAction() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        button("Pin").doClick()
        val apply = requireNotNull(actions().applyValue)
        val consumer = document("src/component.ts")
        WriteCommandAction.runWriteCommandAction(project) {
            consumer.setText(consumer.text.replace("imports: [TuiButton,", "imports: ["))
        }
        selectValue(panel(), "l")
        await("stale import context") { !button("Apply").isEnabled }
        assertEquals(STALE_DOCUMENTATION_MESSAGE, apply("l"))
        assertTrue(
            myFixture.editor.document.text
                .contains("size=\"m\""),
        )
        assertFalse(descendants(panel()).filterIsInstance<JButton>().any { it.text == "Copy" })
    }

    fun testUndoRedoCannotReuseTheRefreshedBindingAction() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        button("Pin").doClick()
        val before = panel()
        selectValue(panel(), "s")
        button("Apply").doClick()
        await("value refresh") { panelOrNull()?.let { it !== before } == true }
        val apply = requireNotNull(actions().applyValue)
        val undo = UndoManager.getInstance(project)
        val editor = TextEditorProvider.getInstance().getTextEditor(myFixture.editor)
        undo.undo(editor)
        assertEquals(STALE_DOCUMENTATION_MESSAGE, apply("l"))
        assertTrue(
            myFixture.editor.document.text
                .contains("size=\"m\""),
        )
        undo.redo(editor)
        assertEquals(STALE_DOCUMENTATION_MESSAGE, apply("l"))
        assertTrue(
            myFixture.editor.document.text
                .contains("size=\"s\""),
        )
    }

    fun testDeletedTargetCannotRedirectAnOldActionToTheNextElement() {
        open("<button tuiButton size=\"m\">First</button>\n<button tuiButton size=\"l\">Second</button>", "size")
        button("Pin").doClick()
        val apply = requireNotNull(actions().applyValue)
        WriteCommandAction.runWriteCommandAction(project) {
            val document = myFixture.editor.document
            document.deleteString(0, document.text.indexOf("\n") + 1)
        }
        val remaining = myFixture.editor.document.text
        assertEquals(STALE_DOCUMENTATION_MESSAGE, apply("s"))
        activate(panel(), "F5")
        assertTrue(labelText(panel()).contains("source target changed"))
        assertEquals(remaining, myFixture.editor.document.text)
    }

    fun testPinUnpinAndCloseRestoreNativeHoverAndDisposeEditorAdapters() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        val suppression =
            documentationField<DesignTokenNativeHoverPopupSuppression>(controller, "nativeHoverSuppression")
        val codeActions = documentationField<TaigaDocumentationCodeActions>(controller, "codeActions")
        val adapters = documentationField<TaigaDocumentationCardEditors>(codeActions, "editors")
        assertSame(myFixture.editor, documentationField<Editor?>(suppression, "editor"))
        assertNotNull(adapters.binding)
        assertNotNull(adapters.template)
        val bindingRange = documentationField<RangeMarker>(requireNotNull(adapters.binding), "marker")
        val elementRange = documentationField<RangeMarker>(requireNotNull(adapters.template), "marker")
        button("Pin").doClick()
        assertNull(documentationField<Editor?>(suppression, "editor"))
        button("Unpin").doClick()
        assertSame(myFixture.editor, documentationField<Editor?>(suppression, "editor"))
        button("Close").doClick()
        assertNull(adapters.binding)
        assertNull(adapters.template)
        assertFalse(bindingRange.isValid)
        assertFalse(elementRange.isValid)
        assertNull(documentationField<Editor?>(suppression, "editor"))
        assertNull(documentationField<Any?>(controller, "refreshTarget"))
        assertNull(panelOrNull())
    }

    fun testNativeCompletionProvidesInstalledDocumentationWithoutOpeningAnInteractiveCard() {
        configure("<button tuiB>Save</button>", "tuiB")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("tuiB") + "tuiB".length)
        val items = myFixture.completeBasic().orEmpty()
        val item = items.firstOrNull { it.lookupString == "tuiButton" }
        assertNotNull("Expected native Angular completion: ${items.map { it.lookupString }}", item)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val file = myFixture.file
        val offset = myFixture.editor.caretModel.offset
        val lookup = requireNotNull(item)
        val promise =
            ReadAction
                .nonBlocking<Pair<DocumentationTarget?, TaigaDocumentationSubject?>> {
                    val target = TaigaQuickDocumentationTargetProvider().documentationTarget(file, lookup, offset)
                    target to TaigaDocumentationResolver.findSubject(file, lookup)
                }.withDocumentsCommitted(project)
                .inSmartMode(project)
                .expireWith(testRootDisposable)
                .submit(AppExecutorUtil.getAppExecutorService())
        val result =
            try {
                await("native completion documentation") { promise.isDone }
                promise.get()
            } finally {
                promise.cancel()
            }
        val (target, subject) = result
        assertNotNull(
            "Native completion subject: $subject; lookup: ${lookup.javaClass.name}; " +
                "object: ${lookup.`object`.javaClass.name}; PSI: ${lookup.psiElement}",
            target,
        )
        assertTrue(subject?.localDocumentation?.angularResolved == true)
        val html = requireNotNull(computeDocumentationBlocking(requireNotNull(target).createPointer())).html
        assertTrue(html.contains("TuiButton"))
        assertTrue(html.contains("@taiga-ui/core"))
        assertNull(panelOrNull())
        assertTrue(shown.isEmpty())
    }

    fun testInlineSharedBindingAndHostDirectiveUseTheHostEditor() {
        val text =
            TaigaDocumentationAngularFixture.CONSUMER.replace(
                "templateUrl: './component.html'",
                "template: `<button tuiButton tuiAux localSized size=\"m\" iconEnd=\"\">Save</button>`",
            )
        val file = myFixture.tempDirFixture.createFile("src/inline.ts", text)
        myFixture.configureFromExistingVirtualFile(file)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(text.indexOf("size=\"m\"") + 1)
        controller.showFromCaret(myFixture.editor)
        await("inline shared input") { panelOrNull() != null }
        val shared = view().resolved as TaigaResolvedDocumentation.Member
        assertEquals(
            setOf("TuiButton", "TuiAux", "LocalSized"),
            shared.receivers.map { it.subject.publicSymbol }.toSet(),
        )
        assertEquals(listOf("m"), shared.localValues())
        val binding = requireNotNull(shared.binding)
        assertEquals(
            binding.text,
            myFixture.editor.document.text
                .substring(binding.startOffset, binding.endOffset),
        )
        myFixture.editor.caretModel.moveToOffset(text.indexOf("iconEnd=\"\"") + 1)
        controller.showFromCaret(myFixture.editor)
        await("inline host-directive input") { panelOrNull() != null }
        val icon = view().resolved as TaigaResolvedDocumentation.Member
        assertEquals("TuiButton", icon.subject.publicSymbol)
        assertEquals("TuiWithIcons", icon.declaration?.publicSymbol)
        assertEquals("iconEnd", icon.property.name)
        assertEquals("Choose icon", button("Choose icon").text)
    }

    fun testPinnedCardIgnoresMouseExitAndUnforcedDismissal() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        button("Pin").doClick()
        val pinnedCard = panel()

        controller.mouseExited(myFixture.editor)
        controller.dismissHover(myFixture.editor)
        assertSame(pinnedCard, panel())

        controller.dismissHover(myFixture.editor, force = true)
        assertNull(panelOrNull())
    }

    fun testUnpinningAfterDocumentChangeDismissesStaleCard() {
        open("<button tuiButton size=\"m\">Save</button>", "size")
        button("Pin").doClick()
        val unpin = requireNotNull(actions().togglePin)

        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.insertString(0, "<!-- changed -->")
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        unpin.invoke()

        assertNull(panelOrNull())
        assertNull(documentationField<Any?>(controller, "currentRequest"))
        assertFalse(documentationField<Boolean>(controller, "pinned"))
    }

    fun testSourceActionClosesCardWhenDeclarationIsNotInLocalFileSystem() {
        open("<button tuiButton size=\"m\">Save</button>", "tuiButton")

        assertNotNull(view().resolved.source)
        requireNotNull(actions().navigateToSource).invoke()

        assertNull(panelOrNull())
        assertNull(documentationField<Any?>(controller, "currentRequest"))
    }

    fun testSourceActionClosesCardAndNavigatesToInstalledDeclaration() {
        open("<button tuiButton size=\"m\">Save</button>", "tuiButton")
        val path = Files.createTempFile("taiga-declaration", ".d.ts")
        val manager = FileEditorManager.getInstance(project)

        try {
            Files.writeString(path, "export declare class TuiButton {}")
            val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path))
            val original = view().resolved as TaigaResolvedDocumentation.Entity
            val resolved =
                original.copy(
                    subject =
                        original.subject.copy(
                            localDocumentation =
                                original.subject.localDocumentation.copy(
                                    source = TaigaDocumentationSource(file.toNioPath(), 0),
                                ),
                        ),
                )
            val request = documentationField<TaigaQuickDocumentationHoverRequest>(controller, "currentRequest")
            val method =
                controller.javaClass
                    .getDeclaredMethod(
                        "popupActions",
                        TaigaQuickDocumentationHoverRequest::class.java,
                        TaigaResolvedDocumentation::class.java,
                        Boolean::class.java,
                    ).apply { isAccessible = true }
            val actions = method.invoke(controller, request, resolved, false) as TaigaDocumentationPopupActions

            requireNotNull(actions.navigateToSource).invoke()

            assertNull(panelOrNull())
            await("installed declaration navigation") { manager.isFileOpen(file) }
        } finally {
            LocalFileSystem.getInstance().findFileByNioFile(path)?.let(manager::closeFile)
            Files.deleteIfExists(path)
        }
    }

    private fun statusPanel(): TaigaDocumentationStatusPanel = documentationField(status(), "panel")

    private fun button(text: String): JButton = button(panel(), text)

    private fun document(path: String) =
        requireNotNull(FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path)))

    private fun setField(
        target: Any,
        name: String,
        value: Any,
    ) {
        target.javaClass
            .getDeclaredField(name)
            .apply { isAccessible = true }
            .set(target, value)
    }
}
