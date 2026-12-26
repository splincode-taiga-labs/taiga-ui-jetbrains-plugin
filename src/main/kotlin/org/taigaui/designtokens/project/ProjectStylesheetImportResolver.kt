package org.taigaui.designtokens.project

import java.nio.file.Path

internal class ProjectStylesheetImportResolver(
    private val imports: (Path) -> List<String>,
) {
    fun resolveImports(
        sourceFile: Path,
        projectRoot: Path,
        workspaceRoot: Path,
    ): List<Path> =
        imports(sourceFile).mapNotNull { importPath ->
            resolveImport(
                sourceFile = sourceFile,
                importPath = importPath,
                projectRoot = projectRoot,
                workspaceRoot = workspaceRoot,
            )
        }

    private fun resolveImport(
        sourceFile: Path,
        importPath: String,
        projectRoot: Path,
        workspaceRoot: Path,
    ): Path? {
        val normalizedImport =
            importPath
                .substringBefore('?')
                .substringBefore('#')
                .removePrefix("~")
                .trim()

        if (
            normalizedImport.isEmpty() ||
            ProjectStylesheetPathResolver.isExternalImport(normalizedImport) ||
            ProjectStylesheetPathResolver.isPackageImport(normalizedImport)
        ) {
            return null
        }

        val importWithoutLeadingSlash = normalizedImport.removePrefix("/")

        return buildList {
            sourceFile.parent?.let { directory -> add(directory.resolve(normalizedImport)) }
            add(projectRoot.resolve(importWithoutLeadingSlash))
            add(workspaceRoot.resolve(importWithoutLeadingSlash))
        }.asSequence()
            .map(ProjectStylesheetPathResolver::normalize)
            .filter { path -> path.startsWith(workspaceRoot) }
            .filterNot { path -> ProjectStylesheetPathResolver.isNodeModulesPath(path, workspaceRoot) }
            .mapNotNull(ProjectStylesheetPathResolver::resolveSourceFile)
            .filter { path -> ProjectStylesheetPathResolver.isWorkspaceStylesheet(path, workspaceRoot) }
            .firstOrNull()
    }
}

internal object ProjectStylesheetImportParser {
    fun parse(
        sourceFile: Path,
        content: CharSequence,
    ): List<String> {
        val extension =
            sourceFile.fileName
                .toString()
                .substringAfterLast('.')
                .lowercase()

        return parse(content, lineComments = extension == "scss" || extension == "less")
    }

    fun parse(
        content: CharSequence,
        lineComments: Boolean = false,
    ): List<String> =
        buildList {
            val tokens = if (lineComments) PREPROCESSOR_TOKENS else CSS_TOKENS
            var body: StringBuilder? = null
            var previousEnd = 0

            for (token in tokens.findAll(content)) {
                body?.append(content, previousEnd, token.range.first)

                when {
                    token.groups["directive"] != null -> body = StringBuilder()
                    token.groups["comment"] != null -> body?.append(' ')
                    token.groups["literal"] != null -> body?.append(token.value)
                    token.value == ";" -> {
                        body?.let { addAll(importPaths(it.toString()).filter(String::isNotEmpty)) }
                        body = null
                    }

                    else -> body = null
                }

                previousEnd = token.range.last + 1
            }
        }

    private fun importPaths(body: String): Sequence<String> {
        val quoted =
            QUOTED_IMPORT_PATTERN
                .findAll(body)
                .map { match -> match.groupValues[1] }
                .toList()

        return if (quoted.isNotEmpty()) {
            quoted.asSequence()
        } else {
            URL_IMPORT_PATTERN
                .findAll(body)
                .map { match -> match.groupValues[1].trim() }
        }
    }

    // Recognize lexical boundaries before extracting static paths. This is not a CSS/Sass evaluator.
    private const val DOUBLE_QUOTED = """"(?:\\.|[^"\\\r\n]++)*+(?:"|(?=[\r\n]|\z))"""
    private const val SINGLE_QUOTED = """'(?:\\.|[^'\\\r\n]++)*+(?:'|(?=[\r\n]|\z))"""
    private const val QUOTED_TOKEN = """(?:$DOUBLE_QUOTED|$SINGLE_QUOTED)"""
    private const val URL_TOKEN = """\burl\((?:$QUOTED_TOKEN|\\.|[^"'\\)]++)*+\)"""
    private const val BLOCK_COMMENT = """/\*.*?(?:\*/|\z)"""
    private const val LINE_COMMENT = """//[^\r\n]*"""
    private const val IMPORT_DIRECTIVE = """@(?:import|use|forward)(?=\s|/\*)"""

    private val CSS_TOKENS = tokens(BLOCK_COMMENT)
    private val PREPROCESSOR_TOKENS = tokens("$BLOCK_COMMENT|$LINE_COMMENT")

    private fun tokens(comments: String): Regex =
        Regex(
            """(?is)(?<comment>$comments)|(?<literal>$QUOTED_TOKEN|$URL_TOKEN)|(?<directive>$IMPORT_DIRECTIVE)|;|[{}]""",
        )

    private val QUOTED_IMPORT_PATTERN = Regex("""[\"']([^\"']+)[\"']""")
    private val URL_IMPORT_PATTERN = Regex("""(?i)url\(\s*[^\"']*?([^\s)]+)\s*\)""")
}
