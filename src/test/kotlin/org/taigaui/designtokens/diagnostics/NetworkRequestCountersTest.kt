package org.taigaui.designtokens.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkRequestCountersTest {
    @Test
    fun countsAreIndependentAndSnapshotsAreStable() {
        val counters = NetworkRequestCounters()
        val initial = counters.snapshot()
        assertEquals(NetworkRequestKind.entries.associateWith { 0L }, initial)

        counters.record(NetworkRequestKind.DOCUMENTATION)
        counters.record(NetworkRequestKind.ICON_PREVIEW)
        counters.record(NetworkRequestKind.DOCUMENTATION)

        assertEquals(0L, initial[NetworkRequestKind.DOCUMENTATION])
        assertEquals(2L, counters.snapshot()[NetworkRequestKind.DOCUMENTATION])
        assertEquals(1L, counters.snapshot()[NetworkRequestKind.ICON_PREVIEW])
        assertEquals(0L, counters.snapshot()[NetworkRequestKind.ICON_CATALOG])
        assertEquals(0L, counters.snapshot()[NetworkRequestKind.RELEASES])
    }
}
