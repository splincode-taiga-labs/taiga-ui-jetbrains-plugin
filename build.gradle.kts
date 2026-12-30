import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.api.DefaultTask
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.ComposedJarTask
import org.jetbrains.intellij.platform.gradle.tasks.PatchPluginXmlTask
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    java
    jacoco
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jlleitschuh.gradle.ktlint")
    id("io.gitlab.arturbosch.detekt")
}

abstract class VerifyMarketplaceDescriptionTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val patchedPluginXml: RegularFileProperty

    @get:Input
    abstract val expectedDescription: Property<String>

    @TaskAction
    fun verify() {
        val generatedXml = patchedPluginXml.get().asFile
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(generatedXml)
        val descriptions = document.getElementsByTagName("description")

        require(descriptions.length == 1) { "Expected exactly one Marketplace description in patched plugin.xml" }
        require(descriptions.item(0).textContent.trim() == expectedDescription.get()) {
            "Patched plugin.xml description differs from the README.md Marketplace section"
        }
    }
}

class MissingTechnologyArguments : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> =
        listOf(
            "-Didea.platform.prefix=PlatformLangXml",
            "-Dintellij.platform.load.app.info.from.resources=true",
        )
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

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

kotlin {
    jvmToolchain(25)
    sourceSets.main {
        kotlin.setSrcDirs(emptyList<String>())
    }
    sourceSets.test {
        kotlin.srcDirs("cli/src/main/kotlin", "cli/src/test/kotlin")
    }
}

sourceSets.main {
    java.setSrcDirs(emptyList<String>())
    resources.include("META-INF/plugin.xml", "META-INF/pluginIcon.svg", "META-INF/pluginIcon_dark.svg")
}

val agentSkillsZip =
    tasks.register<Zip>("agentSkillsZip") {
        archiveFileName.set("taiga-agent-skills.zip")
        destinationDirectory.set(layout.buildDirectory.dir("generated/agent-skills"))
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
        from("skills")
        dependsOn(gradle.includedBuild("taiga-cli-runtime").task(":installDist"))
        from(layout.projectDirectory.dir("cli/build/install/taiga/lib")) {
            into("taiga-ui-webstorm-mcp/runtime/lib")
        }
    }

ktlint {
    verbose.set(true)
    outputToConsole.set(true)
    ignoreFailures.set(false)
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    parallel = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    source.setFrom(
        files(
            "src/main/kotlin",
            "core/src/main/kotlin",
            "src/test/kotlin",
            "cli/src/main/kotlin",
            "cli/src/test/kotlin",
        ),
    )
}

// Detekt 1.23.8 cannot analyze with JVM target 25. Keep the analyzer on Java 21
// independently of the plugin's Java 25 compilation toolchain.
tasks.withType<Detekt>().configureEach {
    jvmTarget = "21"
    val analysisJdk =
        javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    jdkHome.set(analysisJdk.map { it.metadata.installationPath })
}

val localIdePath = providers.gradleProperty("localIdePath").orNull
val debugProjectPath = providers.gradleProperty("debugProjectPath")
val supportedIdeSinceBuild = providers.gradleProperty("supportedIdeSinceBuild")
val supportedIdeUntilBuild = providers.gradleProperty("supportedIdeUntilBuild")
val pluginVerifierIdeVersions =
    providers.gradleProperty("pluginVerifierIdeVersions").map { versions ->
        versions.split(',').map(String::trim)
    }
val marketplaceDescription =
    providers
        .fileContents(layout.projectDirectory.file("README.md"))
        .asText
        .map { readme ->
            val start = "<!-- marketplace-description:start -->"
            val end = "<!-- marketplace-description:end -->"
            val from = readme.indexOf(start)
            val to = readme.indexOf(end)

            require(from >= 0 && to > from) { "Missing or misplaced Marketplace description markers in README.md" }
            require(readme.indexOf(start, from + start.length) == -1 && readme.indexOf(end, to + end.length) == -1) {
                "Marketplace description markers must appear exactly once"
            }

            readme.substring(from + start.length, to).trim().also { html ->
                require(html.isNotBlank()) { "Marketplace description must not be empty" }
                require("]]>" !in html) { "Marketplace description cannot contain a CDATA terminator" }
            }
        }
val zipSignerPath = providers.gradleProperty("zipSignerPath")
val marketplaceChannel =
    providers.gradleProperty("marketplaceChannel").orElse("beta").map { channel ->
        require(channel in setOf("beta", "default")) {
            "marketplaceChannel must be either 'beta' or 'default'"
        }
        channel
    }

dependencies {
    implementation("org.tomlj:tomlj:1.1.1")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly(kotlin("stdlib"))

    intellijPlatform {
        pluginModule(implementation(project(":org.taigaui.designtokens.base")))
        pluginModule(implementation(project(":org.taigaui.designtokens.ide")))
        pluginModule(implementation(project(":org.taigaui.designtokens.mcp")))
        if (localIdePath == null) {
            webstorm(providers.gradleProperty("platformVersion"))
        } else {
            local(localIdePath)
        }

        bundledPlugin("JavaScript")
        bundledPlugin("AngularJS")
        bundledPlugin("com.intellij.css")
        bundledPlugin("com.intellij.modules.json")
        bundledPlugin("com.intellij.mcpServer")
        // Use the last verified CLI version instead of resolving latest metadata on every build.
        pluginVerifier("1.411")
        zipSigner()
        testFramework(TestFrameworkType.Platform)
    }
}

intellijPlatform {
    instrumentCode.set(
        providers
            .gradleProperty("skipInstrumentation")
            .map { !it.toBoolean() }
            .orElse(true),
    )

    pluginConfiguration {
        description.set(marketplaceDescription)

        ideaVersion {
            sinceBuild.set(supportedIdeSinceBuild)
            untilBuild.set(supportedIdeUntilBuild)
        }
    }

    signing {
        zipSignerPath.orNull?.let { path ->
            cliPath.set(file(path))
        }
        certificateChain.set(providers.environmentVariable("CERTIFICATE_CHAIN"))
        privateKey.set(providers.environmentVariable("PRIVATE_KEY"))
        password.set(providers.environmentVariable("PRIVATE_KEY_PASSWORD"))
    }

    publishing {
        token.set(providers.environmentVariable("PUBLISH_TOKEN"))
        channels.set(marketplaceChannel.map { channel -> listOf(channel) })
    }

    pluginVerification {
        ides {
            pluginVerifierIdeVersions.get().forEach { version ->
                create(IntelliJPlatformType.WebStorm, version)
            }
        }
    }
}

val verifyMarketplaceDescription =
    tasks.register<VerifyMarketplaceDescriptionTask>("verifyMarketplaceDescription") {
        group = "verification"
        description = "Verify the patched plugin.xml description matches the README.md Marketplace section"

        patchedPluginXml.set(tasks.named<PatchPluginXmlTask>("patchPluginXml").flatMap { it.outputFile })
        expectedDescription.set(marketplaceDescription)
    }

tasks.named("check") {
    dependsOn(verifyMarketplaceDescription)
}

tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// All integration tests remain in the root plugin project, with access to internal declarations
// of our content modules only. No external dependency is made a Kotlin friend.
val contentModules =
    setOf(":org.taigaui.designtokens.base", ":org.taigaui.designtokens.ide", ":org.taigaui.designtokens.mcp")

// WebStorm resolves lib/modules/<content module name>.jar without the Gradle root project prefix.
contentModules.forEach { path ->
    val moduleName = path.removePrefix(":")
    project(path).tasks.withType<ComposedJarTask>().configureEach {
        archiveBaseName.set(moduleName)
    }
}

tasks.named<KotlinCompile>("compileTestKotlin") {
    friendPaths.from(
        configurations.testCompileClasspath
            .get()
            .incoming
            .artifactView {
                componentFilter { it is ProjectComponentIdentifier && it.projectPath in contentModules }
            }.files,
    )
    contentModules.forEach { module ->
        friendPaths.from(project(module).layout.buildDirectory.dir("classes/kotlin/main"))
    }
}

val withoutMcp = providers.gradleProperty("withoutMcp").isPresent
val withoutAngular = providers.gradleProperty("withoutAngular").isPresent
val withoutTechnology = providers.gradleProperty("withoutTechnology").orNull ?: if (withoutAngular) "AngularJS" else ""
require(withoutTechnology in setOf("", "AngularJS", "JavaScript", "com.intellij.css", "com.intellij.modules.json"))

tasks.test {
    systemProperty("taiga.test.withoutMcp", withoutMcp)
    systemProperty("taiga.test.withoutTechnology", withoutTechnology)
    if (withoutTechnology.isNotEmpty() && withoutTechnology != "AngularJS") {
        // JetBrains' argument provider appends the product-info JVM arguments after
        // system properties. Append our test-only override after that provider.
        jvmArgumentProviders.add(MissingTechnologyArguments())
    }
    if (providers.gradleProperty("validationBenchmark").isPresent) {
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("Measure the current WebStorm run") { true }
    }
    finalizedBy(tasks.jacocoTestReport)
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        events("started", "failed", "skipped")
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    classDirectories.setFrom(contentModules.map { module -> project(module).tasks.named("instrumentCode") })

    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
    }
}

tasks.named<org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask>("prepareTestSandbox") {
    disabledPlugins.add("org.jetbrains.plugins.vue")
    if (withoutMcp) disabledPlugins.add("com.intellij.mcpServer")
    if (withoutTechnology.isNotEmpty()) disabledPlugins.add(withoutTechnology)
}

tasks {
    named("verifyPluginSignature") {
        dependsOn("signPlugin")
    }

    named("publishPlugin") {
        val publishVersion = providers.gradleProperty("pluginVersion").get()

        doFirst {
            require(!publishVersion.endsWith("-SNAPSHOT")) {
                "Refusing to publish a SNAPSHOT plugin version"
            }
        }
    }

    runIde {
        debugProjectPath.orNull?.let { projectPath ->
            args(projectPath)
        }
    }
}
