import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

// Keep the checked-in source tree intact during the first packaging migration.
// Each production source is compiled by exactly one content module.
val adapterPackage = "org/taigaui/designtokens/mcp/"
val sharedMcpFiles =
    setOf(
        "TaigaMcpClient.kt",
        "TaigaMcpProfiles.kt",
        "TaigaMcpServerStatus.kt",
        "TaigaMcpStatus.kt",
        "TaigaMcpStatusPanel.kt",
        "TaigaSkillDetails.kt",
    )
val nativeMcp = project.name == "org.taigaui.designtokens.mcp"

extensions.configure<KotlinJvmProjectExtension> {
    jvmToolchain(25)
    sourceSets.named("main") {
        kotlin.srcDir(rootProject.file("src/main/kotlin"))
        if (nativeMcp) {
            kotlin.include("$adapterPackage**")
            kotlin.exclude(sharedMcpFiles.map { "$adapterPackage$it" })
        } else {
            kotlin.srcDir(rootProject.file("core/src/main/kotlin"))
            kotlin.exclude { entry ->
                entry.path.startsWith(adapterPackage) && entry.name !in sharedMcpFiles
            }
        }
    }
}
