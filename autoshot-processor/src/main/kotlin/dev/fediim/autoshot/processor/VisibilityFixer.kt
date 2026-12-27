/*
 * Copyright 2026 The Fediim Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.fediim.autoshot.processor

import java.io.File

data class VisibilityFixTarget(
    val filePath: String,
    val functionName: String,
    val line: Int? = null,
)

data class VisibilityFixAction(
    val file: String,
    val functionName: String,
    val line: Int?,
    val status: String,
    val detail: String,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "file" to file,
        "functionName" to functionName,
        "line" to line,
        "status" to status,
        "detail" to detail,
    )
}

data class VisibilityFixReport(
    val schemaVersion: String = "1.0",
    val toolVersion: String = VersionInfo.version,
    val dryRun: Boolean,
    val fixedCount: Int,
    val alreadyVisibleCount: Int,
    val notFoundCount: Int,
    val skippedCount: Int,
    val modifiedFiles: List<String>,
    val actions: List<VisibilityFixAction>,
) {
    fun toJson(pretty: Boolean = true): String = JsonCodec.stringify(
        linkedMapOf(
            "schemaVersion" to schemaVersion,
            "toolVersion" to toolVersion,
            "dryRun" to dryRun,
            "fixedCount" to fixedCount,
            "alreadyVisibleCount" to alreadyVisibleCount,
            "notFoundCount" to notFoundCount,
            "skippedCount" to skippedCount,
            "modifiedFiles" to modifiedFiles,
            "actions" to actions.map { it.toJsonMap() },
        ),
        pretty,
    )
}

/**
 * Token-aware visibility fixer that safely converts private top-level `@Composable` preview functions
 * to `internal` without using fragile global regex replacement.
 */
object VisibilityFixer {

    fun loadTargetsFromReport(reportFile: File): List<VisibilityFixTarget> {
        if (!reportFile.exists()) return emptyList()
        val raw = reportFile.readText().trim()
        if (raw.isEmpty()) return emptyList()

        return if (raw.startsWith("{")) {
            val genReport = GenerationReport.fromJsonFile(reportFile)
            genReport.privateViolations.map {
                VisibilityFixTarget(
                    filePath = it.file,
                    functionName = it.functionName,
                    line = it.line,
                )
            }.distinct()
        } else {
            raw.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val parts = line.split('|')
                    if (parts.size < 2) {
                        null
                    } else {
                        VisibilityFixTarget(
                            filePath = parts[0],
                            functionName = parts[1],
                            line = parts.getOrNull(2)?.toIntOrNull(),
                        )
                    }
                }
                .distinct()
        }
    }

    fun fix(
        reportFile: File,
        dryRun: Boolean = false,
        updateTextReport: Boolean = true,
    ): VisibilityFixReport {
        val targets = loadTargetsFromReport(reportFile)
        val actions = mutableListOf<VisibilityFixAction>()
        val modifiedFiles = mutableListOf<String>()
        val unresolvedTargets = mutableListOf<VisibilityFixTarget>()

        val grouped = targets.groupBy { it.filePath }
        for ((filePath, fileTargets) in grouped) {
            val sourceFile = File(filePath)
            if (!sourceFile.exists() || !sourceFile.isFile) {
                fileTargets.forEach { target ->
                    actions.add(
                        VisibilityFixAction(
                            file = filePath,
                            functionName = target.functionName,
                            line = target.line,
                            status = "NOT_FOUND",
                            detail = "Source file does not exist.",
                        ),
                    )
                    unresolvedTargets.add(target)
                }
                continue
            }

            val content = sourceFile.readText()
            val candidates = scanTopLevelComposableFunctions(content)
            val edits = linkedMapOf<Int, Pair<Int, String>>() // startOffset -> (endOffset, replacement)

            for (target in fileTargets) {
                val matching = candidates.filter { cand ->
                    cand.name == target.functionName &&
                        !cand.hasIgnorePreview &&
                        (target.line == null || cand.funLine == target.line)
                }
                val privateMatches = matching.filter { it.privateToken != null }

                when {
                    privateMatches.isNotEmpty() -> {
                        privateMatches.forEach { match ->
                            val tok = match.privateToken!!
                            edits[tok.startOffset] = tok.endOffset to "internal"
                            actions.add(
                                VisibilityFixAction(
                                    file = filePath,
                                    functionName = target.functionName,
                                    line = match.funLine,
                                    status = if (dryRun) "WOULD_FIX" else "FIXED",
                                    detail = "Changed 'private' modifier at line ${tok.line} to 'internal'.",
                                ),
                            )
                        }
                    }

                    matching.isNotEmpty() -> {
                        actions.add(
                            VisibilityFixAction(
                                file = filePath,
                                functionName = target.functionName,
                                line = matching.first().funLine,
                                status = "ALREADY_VISIBLE",
                                detail = "Function '${target.functionName}' is already non-private.",
                            ),
                        )
                    }

                    else -> {
                        actions.add(
                            VisibilityFixAction(
                                file = filePath,
                                functionName = target.functionName,
                                line = target.line,
                                status = "NOT_FOUND",
                                detail = "No matching top-level @Composable function '${target.functionName}' found.",
                            ),
                        )
                        unresolvedTargets.add(target)
                    }
                }
            }

            if (edits.isNotEmpty()) {
                if (!dryRun) {
                    val updated = StringBuilder(content)
                    edits.entries
                        .sortedByDescending { it.key }
                        .forEach { (start, endAndReplacement) ->
                            updated.replace(start, endAndReplacement.first, endAndReplacement.second)
                        }
                    sourceFile.writeText(updated.toString())
                }
                modifiedFiles.add(sourceFile.absolutePath)
            }
        }

        if (!dryRun && updateTextReport && reportFile.exists() && !reportFile.readText().trim().startsWith("{")) {
            if (unresolvedTargets.isEmpty()) {
                reportFile.writeText("")
            } else {
                reportFile.writeText(
                    unresolvedTargets.joinToString("\n") { target ->
                        if (target.line != null) {
                            "${target.filePath}|${target.functionName}|${target.line}"
                        } else {
                            "${target.filePath}|${target.functionName}"
                        }
                    },
                )
            }
        }

        val fixedCount = actions.count { it.status == "FIXED" || it.status == "WOULD_FIX" }
        val alreadyVisibleCount = actions.count { it.status == "ALREADY_VISIBLE" }
        val notFoundCount = actions.count { it.status == "NOT_FOUND" }
        val skippedCount = actions.count { it.status == "SKIPPED" }

        return VisibilityFixReport(
            dryRun = dryRun,
            fixedCount = fixedCount,
            alreadyVisibleCount = alreadyVisibleCount,
            notFoundCount = notFoundCount,
            skippedCount = skippedCount,
            modifiedFiles = modifiedFiles,
            actions = actions,
        )
    }

    private data class ScannedFunction(
        val name: String,
        val funLine: Int,
        val hasIgnorePreview: Boolean,
        val privateToken: Token?,
    )

    private fun scanTopLevelComposableFunctions(content: String): List<ScannedFunction> {
        val tokens = KotlinLexer(content).tokenize()
        val results = mutableListOf<ScannedFunction>()
        var i = 0
        var braceDepth = 0
        val currentAnnotations = mutableListOf<String>()
        val currentModifiers = mutableListOf<Token>()

        fun peek(offset: Int = 0): Token? = if (i + offset < tokens.size) tokens[i + offset] else null
        fun clearPending() {
            currentAnnotations.clear()
            currentModifiers.clear()
        }

        while (i < tokens.size) {
            val tok = tokens[i]
            when (tok.type) {
                TokenType.LBRACE -> {
                    braceDepth++
                    clearPending()
                    i++
                }

                TokenType.RBRACE -> {
                    if (braceDepth > 0) braceDepth--
                    clearPending()
                    i++
                }

                TokenType.ANNOTATION -> {
                    val raw = tok.text.substringBefore('(').removePrefix("@")
                    if (!raw.startsWith("file:")) {
                        currentAnnotations.add(if (raw.contains(':')) raw.substringAfter(':') else raw)
                    }
                    i++
                }

                TokenType.MODIFIER -> {
                    currentModifiers.add(tok)
                    i++
                }

                TokenType.FUN -> {
                    val funLine = tok.line
                    val annos = currentAnnotations.toList()
                    val mods = currentModifiers.toList()
                    clearPending()
                    i++ // skip fun

                    if (braceDepth == 0) {
                        // Skip optional type parameters <...>
                        if (peek()?.text == "<") {
                            var depth = 0
                            while (i < tokens.size) {
                                val t = tokens[i++]
                                if (t.text == "<") depth++
                                if (t.text == ">") {
                                    depth--
                                    if (depth == 0) break
                                }
                            }
                        }
                        if (peek()?.type == TokenType.IDENTIFIER) {
                            val nameTok = tokens[i++]
                            // Exclude extension functions (Receiver.name)
                            val isExt = peek()?.type == TokenType.DOT ||
                                (peek()?.text == "<") ||
                                (peek()?.text == "?" && peek(1)?.type == TokenType.DOT)
                            if (!isExt) {
                                val hasComposable = annos.any { it == "Composable" || it.endsWith(".Composable") }
                                val hasIgnore = annos.any { it == "IgnorePreview" || it.endsWith(".IgnorePreview") }
                                if (hasComposable) {
                                    results.add(
                                        ScannedFunction(
                                            name = nameTok.text,
                                            funLine = funLine,
                                            hasIgnorePreview = hasIgnore,
                                            privateToken = mods.firstOrNull { it.text == "private" },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                TokenType.PACKAGE, TokenType.IMPORT -> {
                    clearPending()
                    i++
                }

                TokenType.IDENTIFIER -> {
                    if (tok.text !in setOf("data", "sealed", "enum", "value", "inner")) {
                        clearPending()
                    }
                    i++
                }

                else -> {
                    if (tok.text == ";") {
                        clearPending()
                    }
                    i++
                }
            }
        }
        return results
    }
}
