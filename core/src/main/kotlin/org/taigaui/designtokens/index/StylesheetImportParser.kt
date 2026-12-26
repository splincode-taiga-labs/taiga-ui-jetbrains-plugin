package org.taigaui.designtokens.index

import java.nio.file.Path

internal object StylesheetImportParser {
    fun parse(
        sourceFile: Path,
        content: CharSequence,
    ): List<String> = parse(content, lineComments = sourceFile.hasLineComments())

    fun parseInstalledImports(
        sourceFile: Path,
        content: CharSequence,
    ): List<String> =
        parse(
            content,
            lineComments = sourceFile.hasLineComments(),
            installedPackage = true,
        )

    fun parse(
        content: CharSequence,
        lineComments: Boolean = false,
    ): List<String> = parse(content, lineComments, installedPackage = false)

    private fun Path.hasLineComments(): Boolean =
        fileName
            .toString()
            .substringAfterLast('.')
            .lowercase() in PREPROCESSOR_EXTENSIONS

    private fun parse(
        content: CharSequence,
        lineComments: Boolean,
        installedPackage: Boolean,
    ): List<String> =
        buildList {
            val tokens = if (lineComments) PREPROCESSOR_TOKENS else CSS_TOKENS
            var body: StringBuilder? = null
            var previousEnd = 0

            for (token in tokens.findAll(content)) {
                body?.append(content, previousEnd, token.range.first)

                when {
                    token.groups["directive"] != null ->
                        body =
                            if (!installedPackage ||
                                token.value.equals("@import", ignoreCase = true)
                            ) {
                                StringBuilder()
                            } else {
                                null
                            }
                    token.groups["comment"] != null -> body?.append(' ')
                    token.groups["literal"] != null -> body?.append(token.value)
                    token.value == ";" -> {
                        body?.let {
                            val paths =
                                if (installedPackage) {
                                    installedImportPaths(
                                        it.toString(),
                                    )
                                } else {
                                    importPaths(it.toString())
                                }
                            addAll(paths.filter(String::isNotEmpty))
                        }
                        body = null
                    }

                    else -> body = null
                }

                previousEnd = token.range.last + 1
            }
        }

    // Preserve the installed graph's existing first quoted static @import path contract.
    private fun installedImportPaths(body: String): Sequence<String> =
        INSTALLED_IMPORT_PATTERN
            .find(body)
            ?.let { match -> sequenceOf(match.groupValues[1].trim()) }
            ?: emptySequence()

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
    private const val IMPORT_DIRECTIVE = """@(?:import|use|forward)(?=\s|/\*|["'(])"""

    private val PREPROCESSOR_EXTENSIONS = setOf("scss", "less")
    private val CSS_TOKENS = tokens(BLOCK_COMMENT)
    private val PREPROCESSOR_TOKENS = tokens("$BLOCK_COMMENT|$LINE_COMMENT")

    private fun tokens(comments: String): Regex =
        Regex(
            """(?is)(?<comment>$comments)|(?<literal>$QUOTED_TOKEN|$URL_TOKEN)|(?<directive>$IMPORT_DIRECTIVE)|;|[{}]""",
        )

    private val INSTALLED_IMPORT_PATTERN =
        Regex("""^\s*(?:\([^)]*\)\s*)?(?:url\(\s*)?['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val QUOTED_IMPORT_PATTERN = Regex("""[\"']([^\"']+)[\"']""")
    private val URL_IMPORT_PATTERN = Regex("""(?i)url\(\s*[^\"']*?([^\s)]+)\s*\)""")
}
