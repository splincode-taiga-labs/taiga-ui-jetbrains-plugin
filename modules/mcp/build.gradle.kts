import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    java
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform.module")
    id("org.jlleitschuh.gradle.ktlint")
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// The shared allowlist defines the native MCP adapter boundary.
val sharedMcpSources =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("gradle/mcp-shared-sources.txt"))
        .asText
        .get()
        .lineSequence()
        .filter(String::isNotBlank)
        .toSet()
val adapterPackage = "org/taigaui/designtokens/mcp/"

kotlin {
    jvmToolchain(25)
    sourceSets.main {
        kotlin.srcDir(rootProject.file("src/main/kotlin"))
        kotlin.include("$adapterPackage**")
        kotlin.exclude(sharedMcpSources)
    }
}

intellijPlatform {
    instrumentCode.set(
        providers.gradleProperty("skipInstrumentation").map { !it.toBoolean() }.orElse(true),
    )
}

ktlint {
    verbose.set(true)
    outputToConsole.set(true)
    ignoreFailures.set(false)
}

sourceSets.main {
    java.srcDir(rootProject.file("src/main/java"))
}

val ideModule = ":org.taigaui.designtokens.ide"
val baseModule = ":org.taigaui.designtokens.base"

dependencies {
    implementation(project(ideModule))
    implementation(project(baseModule))
    implementation("org.tomlj:tomlj:1.1.1")
    intellijPlatform {
        bundledPlugin("JavaScript")
        bundledPlugin("AngularJS")
        bundledPlugin("com.intellij.css")
        bundledPlugin("com.intellij.modules.json")
        bundledPlugin("com.intellij.mcpServer")
    }
}

// The adapter uses existing internal implementation contracts without publishing new APIs.
tasks.named<KotlinCompile>("compileKotlin") {
    friendPaths.from(
        configurations.compileClasspath
            .get()
            .incoming
            .artifactView {
                componentFilter { it is ProjectComponentIdentifier && it.projectPath in setOf(ideModule, baseModule) }
            }.files,
        project(ideModule).layout.buildDirectory.dir("classes/kotlin/main"),
        project(baseModule).layout.buildDirectory.dir("classes/kotlin/main"),
    )
}
