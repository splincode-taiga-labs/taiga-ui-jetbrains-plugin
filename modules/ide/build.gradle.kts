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

apply(from = rootProject.file("gradle/content-modules.gradle.kts"))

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
    resources.srcDir(rootProject.file("core/src/main/resources"))
    resources.exclude("META-INF/**")
}

apply(from = rootProject.file("gradle/angular.gradle.kts"))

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

dependencies {
    implementation("org.tomlj:tomlj:1.1.1")
    intellijPlatform {
        bundledPlugin("JavaScript")
        bundledPlugin("AngularJS")
        bundledPlugin("com.intellij.css")
        bundledPlugin("com.intellij.modules.json")
    }
}
