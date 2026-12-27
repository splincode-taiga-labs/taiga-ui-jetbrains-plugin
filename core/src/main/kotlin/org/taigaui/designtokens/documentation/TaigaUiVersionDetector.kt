package org.taigaui.designtokens.documentation

import org.taigaui.designtokens.packageinfo.PackageJsonReader
import org.taigaui.designtokens.packageinfo.TAIGA_UI_RELEASE_PACKAGES
import org.taigaui.designtokens.packageinfo.TaigaUiPackageLocator
import org.taigaui.designtokens.packageinfo.TaigaUiPackageScope
import java.nio.file.Path

internal data class TaigaUiProjectContext(
    val version: String,
    val majorVersion: Int,
    val versionSourcePackage: String,
    val installedPackages: Set<String>,
    val packageScopeIdentity: String,
    val releasePackageVersions: Map<String, String> = emptyMap(),
)

internal class TaigaUiVersionDetector(
    private val packageLocator: TaigaUiPackageLocator = TaigaUiPackageLocator(),
    private val packageJsonReader: PackageJsonReader = PackageJsonReader(),
) {
    fun detect(sourceFile: Path): TaigaUiProjectContext? = packageLocator.locate(sourceFile)?.let(::detect)

    fun detect(scope: TaigaUiPackageScope): TaigaUiProjectContext? {
        val candidates =
            scope
                .packages
                .values
                .filter { located -> located.name in TAIGA_UI_RELEASE_PACKAGES }
                .sortedWith(
                    compareBy(
                        { located -> if (located.name == CORE_PACKAGE) 0 else 1 },
                        { located -> located.name },
                    ),
                )

        val versions =
            candidates
                .mapNotNull { located ->
                    packageJsonReader.readVersion(located.root.resolve(PACKAGE_JSON))?.let { located.name to it }
                }.toMap()

        return versions.entries.firstNotNullOfOrNull { (name, version) ->
            parseMajor(version)?.let { majorVersion ->
                TaigaUiProjectContext(
                    version = version,
                    majorVersion = majorVersion,
                    versionSourcePackage = name,
                    installedPackages = scope.packages.keys.toSortedSet(),
                    packageScopeIdentity = scope.identity,
                    releasePackageVersions = versions,
                )
            }
        }
    }

    private fun parseMajor(version: String): Int? =
        MAJOR_VERSION
            .find(version.trim())
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()

    private companion object {
        const val CORE_PACKAGE = "@taiga-ui/core"
        const val PACKAGE_JSON = "package.json"
        val MAJOR_VERSION = Regex("^(\\d+)(?:\\.|-|$)")
    }
}
