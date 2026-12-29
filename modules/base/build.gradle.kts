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

val lightSources =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("gradle/base-shared-sources.txt"))
        .asText
        .get()
        .lineSequence()
        .filter(String::isNotBlank)
        .toSet()
val pluginSources = rootProject.file("src/main/kotlin")
val otherSources =
    fileTree(pluginSources) {
        include("**/*.kt")
        exclude(lightSources)
    }.files.map { it.relativeTo(pluginSources).invariantSeparatorsPath }

kotlin {
    jvmToolchain(25)
    sourceSets.main {
        kotlin.srcDir(pluginSources)
        kotlin.srcDir(rootProject.file("core/src/main/kotlin"))
        kotlin.exclude(otherSources)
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
    resources.srcDir(rootProject.file("core/src/main/resources"))
}

apply(from = rootProject.file("gradle/angular.gradle.kts"))

tasks.processResources {
    from(rootProject.file("src/main/resources/messages")) {
        into("messages")
    }
}
