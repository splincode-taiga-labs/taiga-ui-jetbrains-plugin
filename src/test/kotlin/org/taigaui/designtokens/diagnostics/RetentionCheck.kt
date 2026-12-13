package org.taigaui.designtokens.diagnostics

import java.lang.ref.Reference
import java.lang.ref.WeakReference

/** Keep the owner live, otherwise dropping the whole cache would hide retained entries. */
internal fun assertReleased(
    owner: Any,
    label: String,
    probes: List<WeakReference<*>>,
) {
    require(probes.isNotEmpty())
    val control = WeakReference(Any())
    try {
        repeat(5) {
            System.gc()
            if (probes.all { it.refersTo(null) }) return
        }
        check(control.refersTo(null)) { "No GC observed while checking $label" }
        val retained = probes.indices.filterNot { probes[it].refersTo(null) }
        throw AssertionError("$label still reachable at indices $retained")
    } finally {
        Reference.reachabilityFence(owner)
    }
}
