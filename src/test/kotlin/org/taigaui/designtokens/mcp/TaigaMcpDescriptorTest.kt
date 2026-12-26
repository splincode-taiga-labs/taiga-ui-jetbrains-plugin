package org.taigaui.designtokens.mcp

class TaigaMcpDescriptorTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testRegisteredTaigaToolNamesMatchTheStablePublicContract() {
        val expected =
            listOf(
                "taiga_ui_api_at",
                "taiga_ui_apply_deprecated_tokens",
                "taiga_ui_apply_folder_colors",
                "taiga_ui_apply_import_fixes",
                "taiga_ui_check_release",
                "taiga_ui_convert_rem",
                "taiga_ui_get_examples",
                "taiga_ui_get_generation_context",
                "taiga_ui_get_migration_guide",
                "taiga_ui_inspect_app",
                "taiga_ui_inspect_migration",
                "taiga_ui_inspect_nx_migration_plan",
                "taiga_ui_inspect_project",
                "taiga_ui_match_color",
                "taiga_ui_preview_deprecated_tokens",
                "taiga_ui_preview_folder_colors",
                "taiga_ui_preview_import_fixes",
                "taiga_ui_read_api",
                "taiga_ui_resolve_token",
                "taiga_ui_run_migration",
                "taiga_ui_run_nx_migration_plan",
                "taiga_ui_search_api",
                "taiga_ui_search_icons",
                "taiga_ui_search_tokens",
            )
        val actual =
            registeredMcpTools()
                .map { it.descriptor.name }
                .filter { it.startsWith("taiga_ui_") }
                .sorted()

        assertEquals(expected, actual)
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
