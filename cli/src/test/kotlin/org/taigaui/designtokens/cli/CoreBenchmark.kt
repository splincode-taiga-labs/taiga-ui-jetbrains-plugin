package org.taigaui.designtokens.cli

import org.taigaui.designtokens.core.TaigaCatalogStore
import org.taigaui.designtokens.core.TaigaLocalProject
import org.taigaui.designtokens.core.findExample
import org.taigaui.designtokens.documentation.TaigaDocsGuide
import org.taigaui.designtokens.documentation.discovery.TaigaApiCatalog
import org.taigaui.designtokens.icons.filterIconNames
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Path
import kotlin.math.ceil
import kotlin.system.measureNanoTime

fun main(args: Array<String>) {
    val source = Path.of(args[0])
    val iterations = args[1].toInt()
    require(iterations > 0)
    val store = TaigaCatalogStore(Path.of(args[2]), TaigaNetworkAccess { TaigaNetworkMode.OFFLINE_ONLY })
    val warm = TaigaLocalProject(source, store)
    val catalog = lazy { TaigaApiCatalog(requireNotNull(warm.documentation())) }
    val operations: Map<String, (TaigaLocalProject, Lazy<TaigaApiCatalog>) -> Any?> =
        linkedMapOf(
            "search" to { _, api -> api.value.search("tuiButton") },
            "api" to { project, _ -> project.documentation()?.findBySectionId("components/button") },
            "examples" to { project, api ->
                findExample("components/button", project.documentation(), api.value).entry?.example
            },
            "inspect" to { project, _ -> project.inspect() },
            "tokens" to { project, _ -> project.tokens("background") },
            "icons" to { project, _ -> filterIconNames(project.icons(), "search") },
            "context" to { project, _ ->
                project
                    .documentation()
                    ?.index
                    ?.guides
                    ?.get(TaigaDocsGuide.GENERATION_CHECKLIST)
            },
        )
    println("operation,first_ms,repeat_p50_ms,repeat_p95_ms")
    for ((name, operation) in operations) {
        val cold = TaigaLocalProject(source, store)
        val coldCatalog = lazy { TaigaApiCatalog(requireNotNull(cold.documentation())) }
        val first = measureNanoTime { checkNotNull(operation(cold, coldCatalog)) }
        val repeats = List(iterations) { measureNanoTime { checkNotNull(operation(warm, catalog)) } }.sorted()
        println(listOf(name, first.toMillis(), repeats.percentile(.50), repeats.percentile(.95)).joinToString(","))
    }
}

private fun Long.toMillis(): Double = this / 1_000_000.0

private fun List<Long>.percentile(probability: Double): Double = this[ceil(size * probability).toInt() - 1].toMillis()
