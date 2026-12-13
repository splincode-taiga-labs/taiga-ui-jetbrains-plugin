package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.application.ApplicationInfo
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.measureTimedValue

internal fun <T> benchmarkValidation(
    scenario: String,
    release: String,
    files: Int,
    findings: Int,
    prepare: (Int) -> Unit = {},
    measure: () -> T,
    verify: (T) -> Unit,
) {
    val samples =
        List(13) { index ->
            prepare(index)
            val (result, elapsed) = measureTimedValue(measure)
            verify(result)
            elapsed.inWholeMicroseconds
        }
    val report =
        buildJsonObject {
            put("scenario", scenario)
            put("fixture", 1)
            put("ide", ApplicationInfo.getInstance().build.asString())
            put("java", System.getProperty("java.version"))
            put("os", System.getProperty("os.name"))
            put("arch", System.getProperty("os.arch"))
            put("taiga", release)
            put("files", files)
            put("findings", findings)
            put("firstUs", samples.first())
            putJsonArray("repeatsUs") { samples.drop(1).forEach { add(it) } }
        }
    val directory = Files.createDirectories(Path.of("build/reports/validation"))
    Files.writeString(directory.resolve("$scenario.json"), report.toString())
}
