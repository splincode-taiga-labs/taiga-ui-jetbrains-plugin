package org.taigaui.designtokens.core

import org.taigaui.designtokens.documentation.TaigaBundledDocs
import org.taigaui.designtokens.documentation.TaigaDocsCache
import org.taigaui.designtokens.documentation.TaigaDocsLoadResult
import org.taigaui.designtokens.documentation.TaigaDocsRepository
import org.taigaui.designtokens.documentation.TaigaDocsSource
import org.taigaui.designtokens.icons.CdnIconCatalogCache
import org.taigaui.designtokens.icons.CdnIconCatalogRepository
import org.taigaui.designtokens.icons.CdnIconSnapshot
import org.taigaui.designtokens.icons.IconCatalogLoader
import org.taigaui.designtokens.icons.TbankIconCatalogFetcher
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import java.nio.file.Path

internal class TaigaCatalogStore(
    root: Path,
    network: TaigaNetworkAccess,
) {
    val documentationCache = TaigaDocsCache(root.resolve("documentation"))
    val iconCache = CdnIconCatalogCache(root.resolve("icons"))
    private val documentation =
        TaigaDocsRepository(cache = documentationCache, network = network, bundled = TaigaBundledDocs::load)
    private val cdnIcons =
        CdnIconCatalogRepository(
            network,
            TbankIconCatalogFetcher(network, explicit = true),
            iconCache,
        )

    val icons = IconCatalogLoader(network, iconCache)

    fun localDocumentation(source: TaigaDocsSource): TaigaDocsLoadResult? = documentation.loadLocal(source)

    fun updateDocumentation(source: TaigaDocsSource): TaigaDocsLoadResult? =
        documentation.loadFresh(source, explicit = true)

    fun updateIcons(): CdnIconSnapshot? = cdnIcons.update(explicit = true)
}
