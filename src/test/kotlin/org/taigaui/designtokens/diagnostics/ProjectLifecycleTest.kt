package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.util.ui.UIUtil
import org.taigaui.designtokens.documentation.TaigaQuickDocumentationHoverController
import org.taigaui.designtokens.icons.IconCompletionService
import org.taigaui.designtokens.project.DesignTokenIndexService
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

class ProjectLifecycleTest : HeavyPlatformTestCase() {
    private val disposed = AtomicBoolean()
    private var probes = emptyList<WeakReference<*>>()

    fun testLeakProjectServicesAfterClose() {
        Disposer.register(project) { disposed.set(true) }
        probes =
            listOf(
                WeakReference(project.service<DesignTokenIndexService>()),
                WeakReference(project.service<IconCompletionService>()),
                WeakReference(project.service<TaigaQuickDocumentationHoverController>()),
            )
    }

    override fun tearDown() {
        val closed = disposed
        val services = probes
        super.tearDown()
        if (services.isEmpty()) return
        assertTrue("The fixture must dispose its project", closed.get())
        UIUtil.dispatchAllInvocationEvents()
        assertReleased(this, "Closed project services (token index, icons, hover)", services)
    }
}
