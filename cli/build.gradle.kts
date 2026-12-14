import java.util.Properties

plugins {
    application
    jacoco
    kotlin("jvm") version "2.4.10"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

val snapshotVersion =
    providers.fileContents(layout.projectDirectory.file("../gradle.properties")).asText.map { content ->
        Properties().apply { load(content.reader()) }.getProperty("pluginVersion")
    }

version = providers.gradleProperty("pluginVersion").orElse(snapshotVersion).get()

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        kotlin.srcDir("../core/src/main/kotlin")
    }
}

sourceSets.main {
    resources.srcDir("../core/src/main/resources")
}

dependencies {
    implementation("com.google.code.gson:gson:2.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("org.taigaui.designtokens.cli.MainKt")
    applicationName = "taiga"
}

apply(from = "../gradle/angular.gradle.kts")

tasks.processResources {
    val buildVersion = project.version.toString()
    inputs.property("version", buildVersion)
    filesMatching("taiga-cli.properties") {
        expand("version" to buildVersion)
    }
}

distributions.main {
    contents {
        from("../skills") { into("skills") }
        from(tasks.named("stageAngularAdapter")) {
            include("integrations.mjs", "packages.mjs", "typescript.cjs", "TYPESCRIPT-*.txt")
            into("angular")
        }
        from("../LICENSE")
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports.xml.required.set(true)
}

val benchmarkProject = providers.gradleProperty("benchmarkProject")
val benchmarkCache = providers.gradleProperty("benchmarkCache")
val benchmarkIterations = providers.gradleProperty("benchmarkIterations").orElse("30")

tasks.register<JavaExec>("benchmarkCore") {
    group = "verification"
    description = "Measure filesystem-backed core calls without adapter serialization"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.taigaui.designtokens.cli.CoreBenchmarkKt")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    workingDir = rootDir.parentFile
    args(
        benchmarkProject.orElse("test-fixtures/taiga-ui-v5").get(),
        benchmarkIterations.get(),
        benchmarkCache.orElse(layout.buildDirectory.dir("benchmark-cache").map { it.asFile.absolutePath }).get(),
    )
}
