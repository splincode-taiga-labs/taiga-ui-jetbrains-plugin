package org.taigaui.designtokens.documentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class TaigaUiVersionDetectorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val detector = TaigaUiVersionDetector()

    @Test
    fun prefersInstalledCorePackageAsTaigaMajorSource() {
        val workspace = temporaryFolder.newFolder("workspace").toPath()
        createPackage(workspace, "design-tokens", "0.322.0")
        createPackage(workspace, "core", "5.18.0")
        createPackage(workspace, "kit", "5.18.0")
        val sourceFile = createSource(workspace)

        val context = requireNotNull(detector.detect(sourceFile))

        assertEquals(5, context.majorVersion)
        assertEquals("5.18.0", context.version)
        assertEquals("@taiga-ui/core", context.versionSourcePackage)
        assertEquals(
            setOf("@taiga-ui/core", "@taiga-ui/design-tokens", "@taiga-ui/kit"),
            context.installedPackages,
        )
    }

    @Test
    fun resolvesHoistedV4AndNestedV5FromTheirOwnFiles() {
        val workspace = temporaryFolder.newFolder("monorepo").toPath()
        createPackage(workspace, "core", "4.60.0")
        createPackage(workspace, "legacy", "4.60.0")
        val app = Files.createDirectories(workspace.resolve("apps/admin"))
        createPackage(app, "core", "5.18.0")
        createPackage(app, "kit", "5.18.0")

        val v4 = requireNotNull(detector.detect(createSource(workspace.resolve("apps/legacy"))))
        val v5 = requireNotNull(detector.detect(createSource(app)))

        assertEquals("4.60.0", v4.version)
        assertEquals(setOf("@taiga-ui/core", "@taiga-ui/legacy"), v4.installedPackages)
        assertEquals("5.18.0", v5.version)
        assertEquals(setOf("@taiga-ui/core", "@taiga-ui/kit"), v5.installedPackages)
    }

    @Test
    fun ignoresIndependentDesignTokensVersionWhenCoreIsMissing() {
        val workspace = temporaryFolder.newFolder("without-core").toPath()
        createPackage(workspace, "design-tokens", "0.322.0")
        createPackage(workspace, "kit", "5.18.0")
        val sourceFile = createSource(workspace)

        val context = requireNotNull(detector.detect(sourceFile))

        assertEquals(5, context.majorVersion)
        assertEquals("@taiga-ui/kit", context.versionSourcePackage)
    }

    @Test
    fun ignoresIndependentlyVersionedPackagesWhenCoreIsMissing() {
        val workspace = temporaryFolder.newFolder().toPath()
        createPackage(workspace, "design-tokens", "0.322.0")
        createPackage(workspace, "event-plugins", "4.8.0")
        createPackage(workspace, "polymorpheus", "5.0.1")
        createPackage(workspace, "prettier-config", "0.577.0")
        val source = createSource(workspace)

        assertNull(detector.detect(source))

        createPackage(workspace, "kit", "5.37.0")
        val context = requireNotNull(detector.detect(source))
        assertEquals("5.37.0", context.version)
        assertEquals("@taiga-ui/kit", context.versionSourcePackage)
        assertEquals(5, context.installedPackages.size)
    }

    @Test
    fun supportsAnInstalledReleaseAddonWithoutCore() {
        val workspace = temporaryFolder.newFolder().toPath()
        createPackage(workspace, "addon-table", "4.69.0")
        createPackage(workspace, "event-plugins", "5.2.1")

        val context = requireNotNull(detector.detect(createSource(workspace)))
        assertEquals("4.69.0", context.version)
        assertEquals("@taiga-ui/addon-table", context.versionSourcePackage)
    }

    @Test
    fun skipsPackageWithInvalidVersionAndUsesNextCandidate() {
        val workspace = temporaryFolder.newFolder("invalid-core-version").toPath()
        createPackage(workspace, "core", "workspace:*")
        createPackage(workspace, "kit", "5.18.0")
        createPackage(workspace, "proprietary", "5.18.0")
        val sourceFile = createSource(workspace)

        val context = requireNotNull(detector.detect(sourceFile))

        assertEquals(5, context.majorVersion)
        assertEquals("5.18.0", context.version)
        assertEquals("@taiga-ui/kit", context.versionSourcePackage)
        assertEquals(
            setOf("@taiga-ui/core", "@taiga-ui/kit", "@taiga-ui/proprietary"),
            context.installedPackages,
        )
    }

    @Test
    fun parsesMajorFromPrereleaseAndMajorOnlyVersions() {
        listOf(
            "5.0.0-next.1" to 5,
            "4" to 4,
        ).forEachIndexed { index, (version, expectedMajor) ->
            val workspace = temporaryFolder.newFolder("version-$index").toPath()
            createPackage(workspace, "core", version)

            val context = requireNotNull(detector.detect(createSource(workspace)))

            assertEquals(expectedMajor, context.majorVersion)
            assertEquals(version, context.version)
        }
    }

    @Test
    fun filtersBundledMeterDocumentationByInstalledKitVersion() {
        val source = requireNotNull(TaigaDocsSources.forMajor(5))
        val index = requireNotNull(TaigaBundledDocs.load(source)).index
        val meter = requireNotNull(index.findBySectionId("components/meter"))
        val workspace = temporaryFolder.newFolder().toPath()
        val file = createSource(workspace)

        createPackage(workspace, "core", "5.37.0")
        createPackage(workspace, "kit", "5.18.0")
        assertNull(TaigaDocsSnapshot(requireNotNull(detector.detect(file)), index).findBySectionId(meter.sectionId))

        createPackage(workspace, "core", "5.18.0")
        createPackage(workspace, "kit", "5.37.0")
        assertEquals(
            meter,
            TaigaDocsSnapshot(requireNotNull(detector.detect(file)), index).findBySectionId(meter.sectionId),
        )

        createPackage(workspace, "kit", "4.69.0")
        assertNull(TaigaDocsSnapshot(requireNotNull(detector.detect(file)), index).findBySectionId(meter.sectionId))

        createPackage(workspace, "kit", "6.0.0")
        assertNull(TaigaDocsSnapshot(requireNotNull(detector.detect(file)), index).findBySectionId(meter.sectionId))
    }

    @Test
    fun returnsNullWhenTaigaUiPackagesAreMissing() {
        val workspace = temporaryFolder.newFolder("missing").toPath()
        val sourceFile = createSource(workspace)

        assertNull(detector.detect(sourceFile))
    }

    private fun createPackage(
        workspace: Path,
        name: String,
        version: String,
    ) {
        val root = workspace.resolve("node_modules/@taiga-ui/$name")

        Files.createDirectories(root)
        Files.writeString(
            root.resolve("package.json"),
            "{\"name\":\"@taiga-ui/$name\",\"version\":\"$version\"}",
        )
    }

    private fun createSource(workspace: Path): Path {
        val source = workspace.resolve("src/app.ts")

        Files.createDirectories(source.parent)
        Files.writeString(source, "export const app = true;")

        return source
    }
}
