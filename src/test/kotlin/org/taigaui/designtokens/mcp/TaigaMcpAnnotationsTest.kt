package org.taigaui.designtokens.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TaigaMcpAnnotationsTest {
    @Test
    fun `legacy descriptor remains unchanged`() {
        val descriptor = LegacyDescriptor("tool")

        assertSame(descriptor, descriptor.withTaigaMcpAnnotations(TaigaMcpEffect.LOCAL_READ))
    }

    @Test
    fun `annotations preserve the 262 descriptor fields`() {
        val descriptor =
            Descriptor262("tool", "Title", "Description", "category", "fully.qualified", "input", "output", null)

        val annotated = descriptor.withTaigaMcpAnnotations(TaigaMcpEffect.LOCAL_READ)

        assertEquals(descriptor.copy(annotations = Hints(null, true, false, null, false)), annotated)
    }

    @Test
    fun `annotations preserve the 263 display description and classify each effect`() {
        val descriptor =
            Descriptor263("tool", null, "Description", "Display", "category", "qualified", "input", null, null)

        for ((effect, expected) in listOf(
            TaigaMcpEffect.LOCAL_READ to Hints(null, true, false, null, false),
            TaigaMcpEffect.REMOTE_READ to Hints(null, true, false, null, true),
            TaigaMcpEffect.CACHE_LOOKUP to Hints(null, false, true, null, true),
            TaigaMcpEffect.LOCAL_WRITE to Hints(null, false, true, null, false),
            TaigaMcpEffect.MIGRATION to Hints(null, false, true, null, true),
        )) {
            assertEquals(descriptor.copy(annotations = expected), descriptor.withTaigaMcpAnnotations(effect))
        }
    }

    data class LegacyDescriptor(
        val name: String,
    )

    data class Hints(
        val title: String?,
        val readOnlyHint: Boolean?,
        val destructiveHint: Boolean?,
        val idempotentHint: Boolean?,
        val openWorldHint: Boolean?,
    )

    data class Descriptor262(
        val name: String,
        val title: String?,
        val description: String,
        val category: String,
        val fullyQualifiedName: String,
        val inputSchema: String,
        val outputSchema: String?,
        val annotations: Hints?,
    )

    data class Descriptor263(
        val name: String,
        val title: String?,
        val description: String,
        val displayDescription: String?,
        val category: String,
        val fullyQualifiedName: String,
        val inputSchema: String,
        val outputSchema: String?,
        val annotations: Hints?,
    )
}
