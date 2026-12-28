pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }

    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.4.10"
        id("org.jetbrains.intellij.platform") version "2.19.0"
        id("org.jetbrains.intellij.platform.module") version "2.19.0"
        id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
        id("io.gitlab.arturbosch.detekt") version "1.23.8"
    }
}

rootProject.name = "taiga-ui-jetbrains-plugin"

include(":org.taigaui.designtokens.base", ":org.taigaui.designtokens.ide", ":org.taigaui.designtokens.mcp")
project(":org.taigaui.designtokens.base").projectDir = file("modules/base")
project(":org.taigaui.designtokens.ide").projectDir = file("modules/ide")
project(":org.taigaui.designtokens.mcp").projectDir = file("modules/mcp")

includeBuild("cli") {
    name = "taiga-cli-runtime"
}
