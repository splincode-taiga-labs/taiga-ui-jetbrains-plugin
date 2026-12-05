package org.taigaui.designtokens.mcp

internal enum class TaigaMcpEffect(
    val changesProject: Boolean,
    val readOnly: Boolean,
    val openWorld: Boolean,
) {
    LOCAL_READ(false, true, false),
    REMOTE_READ(false, true, true),
    CACHE_LOOKUP(false, false, true),
    LOCAL_WRITE(true, false, false),
    MIGRATION(true, false, true),
    ;

    // Cache refreshes can replace existing cached files. Never advertise them as additive.
    val destructive: Boolean
        get() = !readOnly
}

internal val taigaMcpEffects =
    buildMap {
        fun register(
            effect: TaigaMcpEffect,
            vararg names: String,
        ) {
            for (name in names) {
                put("taiga_ui_$name", effect)
            }
        }

        register(
            TaigaMcpEffect.LOCAL_READ,
            "inspect_project",
            "inspect_app",
            "search_tokens",
            "resolve_token",
            "match_color",
            "preview_folder_colors",
            "preview_deprecated_tokens",
            "preview_import_fixes",
            "convert_rem",
            "inspect_migration",
            "inspect_nx_migration_plan",
        )
        register(TaigaMcpEffect.REMOTE_READ, "check_release")
        register(
            TaigaMcpEffect.CACHE_LOOKUP,
            "search_api",
            "read_api",
            "api_at",
            "get_examples",
            "get_generation_context",
            "get_migration_guide",
            "search_icons",
        )
        register(
            TaigaMcpEffect.LOCAL_WRITE,
            "apply_folder_colors",
            "apply_deprecated_tokens",
            "apply_import_fixes",
        )
        register(TaigaMcpEffect.MIGRATION, "run_migration", "run_nx_migration_plan")
    }
