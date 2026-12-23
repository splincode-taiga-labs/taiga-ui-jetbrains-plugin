package org.taigaui.designtokens.mcp

class TaigaMcpDescriptorTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testAllDiscoveryToolsAreRegisteredWithTheBundledMcpProvider() {
        val names = registeredMcpTools().map { it.descriptor.name }

        for (name in listOf(
            "inspect_project",
            "inspect_app",
            "check_release",
            "search_api",
            "read_api",
            "api_at",
            "get_examples",
            "get_generation_context",
            "get_migration_guide",
            "search_tokens",
            "resolve_token",
            "match_color",
            "preview_folder_colors",
            "apply_folder_colors",
            "preview_deprecated_tokens",
            "apply_deprecated_tokens",
            "preview_import_fixes",
            "apply_import_fixes",
            "search_icons",
            "convert_rem",
            "inspect_migration",
            "run_migration",
            "inspect_nx_migration_plan",
            "run_nx_migration_plan",
        )) {
            assertTrue(name, "taiga_ui_$name" in names)
        }
    }

    fun testAllTaigaToolsHaveAnExplicitEffectAndNativeHints() {
        val tools = registeredMcpTools().filter { it.descriptor.name.startsWith("taiga_ui_") }

        assertEquals(taigaMcpEffects.keys, fixtureBudgets.keys)
        assertTrue(fixtureBudgets.values.all { it > 0 })
        assertEquals(taigaMcpEffects.keys, tools.map { it.descriptor.name }.toSet())
        for (tool in tools) {
            val descriptor = tool.descriptor
            val effect = taigaMcpEffects.getValue(descriptor.name)
            val hints = requireNotNull(descriptor.annotations) { "Missing annotations for ${descriptor.name}" }

            assertEquals(descriptor.name, effect.readOnly, hints.readOnlyHint)
            assertEquals(descriptor.name, effect.destructive, hints.destructiveHint)
            assertEquals(descriptor.name, effect.openWorld, hints.openWorldHint)
        }
    }
}
