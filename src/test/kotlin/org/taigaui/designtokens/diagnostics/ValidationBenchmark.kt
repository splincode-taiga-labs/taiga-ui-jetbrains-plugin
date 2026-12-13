package org.taigaui.designtokens.diagnostics

import com.intellij.openapi.application.ApplicationInfo
import com.sun.management.OperatingSystemMXBean
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.lang.management.ManagementFactory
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
    val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
    val memory = ManagementFactory.getMemoryMXBean()
    val cpu = mutableListOf<Long>()
    val heap = mutableListOf<Long>()
    val rss = mutableListOf<Long>()
    val samples =
        List(13) { index ->
            prepare(index)
            val start = os.processCpuTime
            val (result, elapsed) = measureTimedValue(measure)
            val end = os.processCpuTime
            check(start >= 0 && end >= start) { "Process CPU time unavailable" }
            cpu.add((end - start) / 1000)
            heap.add(memory.heapMemoryUsage.used)
            if (os.name == "Linux") rss.add(residentBytes())
            verify(result)
            elapsed.inWholeMicroseconds
        }
    val report =
        buildJsonObject {
            put("scenario", scenario)
            put("fixture", 2)
            put("processors", os.availableProcessors)
            putJsonArray("cpuUs") { cpu.forEach { add(it) } }
            putJsonArray("heapBytes") { heap.forEach { add(it) } }
            putJsonArray("rssBytes") { rss.forEach { add(it) } }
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

private fun residentBytes(): Long {
    val line = Files.readAllLines(Path.of("/proc/self/status")).single { it.startsWith("VmRSS:") }
    val kibibytes = line.substringAfter(':').substringBefore("kB")
    return kibibytes.trim().toLong() * 1024
}
