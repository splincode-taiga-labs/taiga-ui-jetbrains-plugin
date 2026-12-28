package org.taigaui.designtokens.migration

import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import org.taigaui.designtokens.packageinfo.PackageJsonReader
import org.taigaui.designtokens.packageinfo.readBoundedPackageJson
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

internal data class TaigaMigrationPlan(
    val root: Path,
    val cli: TaigaMigrationCli,
    val script: Path,
) {
    val migrationsFile: Path = root.resolve("migrations.json")

    suspend fun run(execute: suspend (List<String>) -> Unit) {
        checkNoExistingPlan()
        execute(cli.updateArguments)

        if (cli == TaigaMigrationCli.NX) {
            check(migrationsFile.isRegularFileWithoutFollowingLinks()) {
                "Nx did not generate migrations.json. Review its output and package.json before retrying."
            }

            readTaigaMigrationEntries(readNxMigrationSnapshot(migrationsFile))
            execute(RUN_NX_MIGRATIONS)
        }

        checkInstalledV5()
    }

    fun checkInstalledV5() {
        check(installedCdkMajor(root) == "5") {
            "The CLI finished, but the workspace does not have Taiga UI CDK v5 installed. Review the output."
        }
    }

    fun checkNoExistingPlan() {
        check(cli != TaigaMigrationCli.NX || Files.notExists(migrationsFile, LinkOption.NOFOLLOW_LINKS)) {
            "This workspace already has a migrations.json file. Finish or archive that migration plan first."
        }
    }
}

internal enum class TaigaMigrationCli(
    val command: String,
    val updateArguments: List<String>,
) {
    ANGULAR("ng", listOf("update", CDK_TARGET)),
    NX("nx", listOf("migrate", CDK_TARGET, "--interactive=false")),
}

internal fun prepareTaigaMigration(
    selected: Path,
    projectRoot: Path,
): TaigaMigrationPlan {
    val plan = resolveTaigaMigrationWorkspace(selected, projectRoot)

    check(installedCdkMajor(plan.root) == "4") {
        "Install Taiga UI CDK v4 in this workspace before running the v4 to v5 migration."
    }
    plan.checkNoExistingPlan()

    return plan
}

internal data class NewTaigaMigrationPlan(
    val workspace: TaigaMigrationPlan,
    val revision: String,
)

internal fun prepareNewTaigaMigration(
    selected: Path,
    projectRoot: Path,
): NewTaigaMigrationPlan {
    val workspace = prepareTaigaMigration(selected, projectRoot)
    return NewTaigaMigrationPlan(workspace, workspace.migrationRevision())
}

internal fun TaigaMigrationPlan.migrationRevision(snapshot: String? = null): String {
    val cliPackage = if (cli == TaigaMigrationCli.NX) "nx" else "@angular/cli"
    val realScript = script.toRealPath()
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(Files.newInputStream(realScript), digest).use { it.transferTo(OutputStream.nullOutputStream()) }

    val fields =
        listOf(
            root.toString(),
            cli.command,
            readMigrationManifest(root.resolve("package.json")),
            manifestRevision(root.resolve("node_modules/$cliPackage/package.json")),
            realScript.toString(),
            HexFormat.of().formatHex(digest.digest()),
            manifestRevision(root.resolve("node_modules/@taiga-ui/cdk/package.json")),
            if (snapshot == null) "new" else "saved:$snapshot",
        )

    return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(fields.joinToString("\u0000").toByteArray()),
    )
}

private fun manifestRevision(path: Path): String =
    if (Files.notExists(path)) "missing" else "present:" + readMigrationManifest(path)

private fun readMigrationManifest(path: Path): String =
    checkNotNull(readBoundedPackageJson(path)) {
        "Cannot read migration manifest $path as a regular UTF-8 file within the 1 MiB limit."
    }

internal fun resolveTaigaMigrationWorkspace(
    selected: Path,
    projectRoot: Path,
): TaigaMigrationPlan {
    val root = projectRoot.toRealPath()
    val folder = selected.toRealPath()

    check(folder.startsWith(root) && Files.isDirectory(folder)) {
        "Select a folder inside this project."
    }

    val workspace =
        generateSequence(folder, Path::getParent)
            .takeWhile { it.startsWith(root) }
            .firstOrNull {
                Files.isRegularFile(it.resolve("nx.json")) || Files.isRegularFile(it.resolve("angular.json"))
            } ?: error("No Angular or Nx workspace was found above the selected folder.")
    val cli = if (Files.isRegularFile(workspace.resolve("nx.json"))) TaigaMigrationCli.NX else TaigaMigrationCli.ANGULAR
    val script =
        when (cli) {
            TaigaMigrationCli.ANGULAR -> workspace.resolve("node_modules/@angular/cli/bin/ng.js")
            TaigaMigrationCli.NX -> resolveNxBin(workspace.resolve("node_modules/nx"))
        }

    check(Files.isRegularFile(workspace.resolve("package.json")) && script != null && Files.isRegularFile(script)) {
        "Install the workspace dependencies first. The local ${cli.command} CLI is required."
    }
    check(
        generateSequence(folder, Path::getParent).takeWhile { it != workspace }.none {
            Files.exists(it.resolve("node_modules/@taiga-ui")) || Files.exists(it.resolve(".pnp.cjs"))
        },
    ) {
        "The selected folder has its own Taiga UI installation. Select the root of its Angular or Nx workspace."
    }
    return TaigaMigrationPlan(workspace, cli, script)
}

private fun resolveNxBin(packageRoot: Path): Path? {
    val manifestPath = packageRoot.resolve("package.json")
    if (Files.notExists(manifestPath)) return null
    val manifest = readMigrationManifest(manifestPath)
    val bin =
        try {
            JsonParser
                .parseString(manifest)
                .takeIf(JsonElement::isJsonObject)
                ?.asJsonObject
                ?.get("bin")
        } catch (_: JsonParseException) {
            null
        }
    val entry = if (bin?.isJsonObject == true) bin.asJsonObject.get("nx") else bin
    val executable = entry?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
    val path = executable?.takeIf { it.isString }?.asString?.takeIf(String::isNotBlank)
    val relative =
        path?.let {
            try {
                Path.of(it)
            } catch (_: InvalidPathException) {
                null
            }
        }
    return relative
        ?.takeIf { it.root == null }
        ?.let(packageRoot::resolve)
        ?.normalize()
        ?.takeIf { it.startsWith(packageRoot) }
}

internal fun Path.isRegularFileWithoutFollowingLinks(): Boolean = Files.isRegularFile(this, LinkOption.NOFOLLOW_LINKS)

private fun installedCdkMajor(root: Path): String? =
    PackageJsonReader()
        .readMetadata(root.resolve("node_modules/@taiga-ui/cdk/package.json"))
        ?.takeIf { it.name == "@taiga-ui/cdk" }
        ?.version
        ?.substringBefore('.')

internal val RUN_NX_MIGRATIONS = listOf("migrate", "--run-migrations=migrations.json")

private const val CDK_TARGET = "@taiga-ui/cdk@5"
