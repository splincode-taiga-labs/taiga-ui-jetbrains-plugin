package org.taigaui.designtokens.core

import org.taigaui.designtokens.diagnostics.TaigaDoctorReport
import org.taigaui.designtokens.diagnostics.TaigaProjectDoctor
import org.taigaui.designtokens.documentation.TaigaDocsCacheStatus
import org.taigaui.designtokens.documentation.TaigaDocsLoadResult
import org.taigaui.designtokens.documentation.TaigaDocsSnapshot
import org.taigaui.designtokens.documentation.TaigaDocsSources
import org.taigaui.designtokens.documentation.TaigaUiProjectContext
import org.taigaui.designtokens.documentation.TaigaUiVersionDetector
import org.taigaui.designtokens.index.DesignTokenDeclaration
import org.taigaui.designtokens.index.DesignTokensPackageScanner
import org.taigaui.designtokens.packageinfo.DesignTokensPackageResolver
import java.nio.file.Path

internal class TaigaLocalProject(
    private val source: Path,
    private val store: TaigaCatalogStore,
) {
    val installed: TaigaUiProjectContext? by lazy { TaigaUiVersionDetector().detect(source) }
    private val documentation = mutableMapOf<Int, TaigaDocsLoadResult>()
    private val declarations by lazy {
        DesignTokensPackageResolver().resolve(source)?.let(DesignTokensPackageScanner()::scanAll).orEmpty()
    }

    fun documentation(version: String? = null): TaigaDocsSnapshot? {
        val major = version?.substringBefore('.')?.toInt() ?: installed?.majorVersion ?: return null
        val docsSource = TaigaDocsSources.forMajor(major)
        val load =
            docsSource?.let { documentation[major] ?: store.localDocumentation(it)?.also { documentation[major] = it } }
        return load?.index?.let { index ->
            val context =
                installed.takeIf { version == null } ?: TaigaUiProjectContext(
                    version = version ?: "$major",
                    majorVersion = major,
                    versionSourcePackage = "",
                    installedPackages = index.entities.flatMap { it.packageNames }.toSet(),
                    packageScopeIdentity = "",
                )
            TaigaDocsSnapshot(context, index, filterVersion = version == null || '.' in version)
        }
    }

    fun inspect(): TaigaDoctorReport =
        TaigaProjectDoctor(cdnIconCache = store.iconCache).inspectWithSources(source) {
            if (store.documentationCache.hasContent(
                    it,
                )
            ) {
                TaigaDocsCacheStatus.ON_DISK
            } else {
                TaigaDocsCacheStatus.NOT_CACHED
            }
        }

    fun tokens(query: String): Map<String, List<DesignTokenDeclaration>> =
        declarations
            .filter { it.name.contains(query.trim(), ignoreCase = true) }
            .groupBy(DesignTokenDeclaration::name)
            .toSortedMap()

    fun icons(): List<String> =
        store.icons
            .resolveScopeRoot(source)
            ?.let(store.icons::load)
            .orEmpty()
}
