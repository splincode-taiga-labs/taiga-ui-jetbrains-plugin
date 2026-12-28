import org.gradle.language.jvm.tasks.ProcessResources

val adapter = rootProject.file(if (rootProject.projectDir.name == "cli") "../tools/angular" else "tools/angular")
val output = layout.buildDirectory.dir("angular-adapter")
val stageAngularAdapter =
    tasks.register<Exec>("stageAngularAdapter") {
        workingDir(adapter)
        inputs.files(fileTree(adapter) { include("*.mjs", "package*.json") })
        outputs.dir(output.map { it.dir("resources") })
        commandLine("node", "stage.mjs", output.get().asFile.absolutePath)
    }

tasks.named<ProcessResources>("processResources") {
    from(stageAngularAdapter) { into("angular-adapter") }
}
