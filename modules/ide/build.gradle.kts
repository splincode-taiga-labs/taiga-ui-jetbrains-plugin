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
val lightSources =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("gradle/base-shared-sources.txt"))
        .asText
        .get()
        .lineSequence()
        .filter(String::isNotBlank)
        .toSet()
val pluginSources = rootProject.file("src/main/kotlin")
val adapterSources =
    fileTree(pluginSources) {
        include("org/taigaui/designtokens/mcp/**")
        exclude(sharedMcpSources)
    }.files.map { it.relativeTo(pluginSources).invariantSeparatorsPath }

kotlin {
    jvmToolchain(25)
    sourceSets.main {
        kotlin.srcDir(pluginSources)
        kotlin.exclude(adapterSources + lightSources)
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
    resources.srcDir(rootProject.file("src/main/resources"))
    resources.exclude("META-INF/**", "messages/**")
}

tasks.processResources {
    from(rootProject.tasks.named("agentSkillsZip"))
    from(rootProject.file("skills")) {
        include(
            "taiga-ui-review/SKILL.md",
            "taiga-ui-review/references/review.md",
            "taiga-ui/references/tools.md",
            "taiga-ui/references/angular-ui-validation.md",
        )
        into("agent-skills")
    }
}

val baseModule = ":org.taigaui.designtokens.base"

dependencies {
    implementation(project(baseModule))
    implementation("org.tomlj:tomlj:1.1.1")
    intellijPlatform {
        bundledPlugin("JavaScript")
        bundledPlugin("AngularJS")
        bundledPlugin("com.intellij.css")
        bundledPlugin("com.intellij.modules.json")
    }
}

tasks.named<KotlinCompile>("compileKotlin") {
    friendPaths.from(
        configurations.compileClasspath
            .get()
            .incoming
            .artifactView {
                componentFilter { it is ProjectComponentIdentifier && it.projectPath == baseModule }
            }.files,
        project(baseModule).layout.buildDirectory.dir("classes/kotlin/main"),
    )
}
