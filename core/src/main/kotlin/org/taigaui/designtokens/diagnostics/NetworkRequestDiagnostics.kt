package org.taigaui.designtokens.diagnostics

import java.util.concurrent.atomic.AtomicLongArray

internal enum class NetworkRequestKind(
    val key: String,
) {
    DOCUMENTATION("documentation"),
    ICON_CATALOG("iconCatalog"),
    ICON_PREVIEW("iconPreview"),
    RELEASES("releases"),
}

internal class NetworkRequestCounters {
    private val counts = AtomicLongArray(NetworkRequestKind.entries.size)

    fun record(kind: NetworkRequestKind) {
        counts.incrementAndGet(kind.ordinal)
    }

    fun snapshot(): Map<NetworkRequestKind, Long> =
        NetworkRequestKind.entries.associateWith { kind -> counts.get(kind.ordinal) }
}

internal object NetworkRequestDiagnostics {
    private val counters = NetworkRequestCounters()

    fun record(kind: NetworkRequestKind) = counters.record(kind)

    fun snapshot(): Map<NetworkRequestKind, Long> = counters.snapshot()
}
