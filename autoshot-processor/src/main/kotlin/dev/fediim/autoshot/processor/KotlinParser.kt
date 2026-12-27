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

data class ParsedAnnotation(val name: String, val args: String, val fullText: String)

data class PreviewParameterInfo(
    val name: String,
    val type: String,
    val annotationText: String,
    val useNamedArg: Boolean = false,
)

data class PreviewFunctionInfo(
    val name: String,
    val packageName: String,
    val filePath: String,
    val isPrivate: Boolean,
    val isInternal: Boolean,
    val previewAnnotations: List<ParsedAnnotation>,
    val previewParameter: PreviewParameterInfo?,
    val line: Int = 1,
    val privateModifierStartOffset: Int? = null,
    val privateModifierEndOffset: Int? = null,
)

data class CustomAnnotationInfo(
    val name: String,
    val annotations: List<ParsedAnnotation>,
)

class KotlinParser(private val content: String, private val filePath: String) {
    var packageName = ""
    val imports = mutableListOf<String>()
    val importAliases = mutableMapOf<String, String>()
    val customAnnotations = mutableListOf<CustomAnnotationInfo>()
    val previewFunctions = mutableListOf<PreviewFunctionInfo>()
    val ignoredPreviews = mutableListOf<IgnoredPreviewEntry>()
    val diagnostics = mutableListOf<Diagnostic>()

    fun parse(knownPreviewAnnotations: Set<String>) {
        val tokens = KotlinLexer(content).tokenize()
        var i = 0
        var braceDepth = 0

        fun peekToken(offset: Int = 0): Token? = if (i + offset < tokens.size) tokens[i + offset] else null
        fun nextToken(): Token? = if (i < tokens.size) tokens[i++] else null

        fun readQualifiedName(): String {
            val first = peekToken() ?: return ""
            if (first.type != TokenType.IDENTIFIER && first.type != TokenType.MODIFIER) return ""
            val sb = StringBuilder(nextToken()!!.text)
            while (peekToken()?.type == TokenType.DOT) {
                val afterDot = peekToken(1) ?: break
                if (afterDot.type == TokenType.IDENTIFIER || afterDot.type == TokenType.MODIFIER) {
                    nextToken() // .
                    sb.append('.').append(nextToken()!!.text)
                } else {
                    break
                }
            }
            return sb.toString()
        }

        fun consumeAngleGroup(): Boolean {
            if (peekToken()?.text != "<") return false
            var depth = 0
            while (i < tokens.size) {
                val t = tokens[i++]
                if (t.text == "<") depth++
                if (t.text == ">") {
                    depth--
                    if (depth == 0) return true
                }
            }
            return true
        }

        val currentAnnotations = mutableListOf<ParsedAnnotation>()
        val currentModifiers = mutableListOf<Token>()

        fun clearPending() {
            currentAnnotations.clear()
            currentModifiers.clear()
        }

        while (i < tokens.size) {
            val token = tokens[i]
            when (token.type) {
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

                TokenType.PACKAGE -> {
                    i++
                    val pkg = readQualifiedName()
                    if (pkg.isNotEmpty()) {
                        packageName = pkg
                    }
                    clearPending()
                }

                TokenType.IMPORT -> {
                    i++
                    var importText = readQualifiedName()
                    if (importText.isNotEmpty()) {
                        if (peekToken()?.type == TokenType.DOT && peekToken(1)?.text == "*") {
                            i += 2
                            importText += ".*"
                        } else if (peekToken()?.text == "as" && peekToken(1)?.type == TokenType.IDENTIFIER) {
                            i++ // consume 'as'
                            val alias = nextToken()!!.text
                            importAliases[alias] = importText
                            importText = "$importText as $alias"
                        }
                        imports.add(importText)
                    }
                    clearPending()
                }

                TokenType.ANNOTATION -> {
                    val annotationText = token.text
                    val rawName = annotationText.substringBefore('(').removePrefix("@")
                    val args = if (annotationText.contains('(')) "(" + annotationText.substringAfter('(') else ""
                    if (!rawName.startsWith("file:")) {
                        val normalizedName = if (rawName.contains(':')) rawName.substringAfter(':') else rawName
                        currentAnnotations.add(ParsedAnnotation(normalizedName, args, annotationText))
                    }
                    i++
                }

                TokenType.MODIFIER -> {
                    currentModifiers.add(token)
                    i++
                }

                TokenType.IDENTIFIER -> {
                    if (braceDepth == 0 && token.text == "annotation" && peekToken(1)?.text == "class") {
                        i += 2 // skip annotation class
                        val nameToken = nextToken()
                        if (nameToken != null && nameToken.type == TokenType.IDENTIFIER) {
                            val isPreviewAnnotated = currentAnnotations.any { ann ->
                                isPreviewAnnotationName(ann.name, knownPreviewAnnotations)
                            }
                            if (isPreviewAnnotated) {
                                customAnnotations.add(CustomAnnotationInfo(nameToken.text, currentAnnotations.toList()))
                            }
                        }
                        clearPending()
                    } else if (token.text in NON_DECLARATION_PREFIX_KEYWORDS) {
                        i++
                    } else {
                        clearPending()
                        i++
                    }
                }

                TokenType.FUN -> {
                    val funLine = token.line
                    val annos = currentAnnotations.toList()
                    val mods = currentModifiers.toList()
                    clearPending()
                    i++ // consume fun

                    val hasTypeParameters = consumeAngleGroup()

                    // Handle nullable or parenthesized receiver like fun (() -> Unit).Foo()
                    var isExtension = false
                    var functionName: String? = null
                    if (peekToken()?.type == TokenType.LPAREN) {
                        // Anonymous function or function-type receiver; skip parens
                        var parenDepth = 0
                        while (i < tokens.size) {
                            val t = tokens[i++]
                            if (t.type == TokenType.LPAREN) parenDepth++
                            if (t.type == TokenType.RPAREN) {
                                parenDepth--
                                if (parenDepth == 0) break
                            }
                        }
                        if (peekToken()?.text == "?") i++
                        if (peekToken()?.type == TokenType.DOT) {
                            isExtension = true
                            i++
                            val nameTok = nextToken()
                            if (nameTok?.type == TokenType.IDENTIFIER) {
                                functionName = nameTok.text
                            }
                        }
                    } else if (peekToken()?.type == TokenType.IDENTIFIER) {
                        var candidate = nextToken()!!.text
                        while (true) {
                            if (peekToken()?.text == "<") {
                                consumeAngleGroup()
                            }
                            if (peekToken()?.text == "?") {
                                i++
                            }
                            if (peekToken()?.type == TokenType.DOT) {
                                isExtension = true
                                i++ // consume dot
                                val nextIdent = nextToken()
                                if (nextIdent?.type == TokenType.IDENTIFIER) {
                                    candidate = nextIdent.text
                                } else {
                                    break
                                }
                            } else {
                                break
                            }
                        }
                        functionName = candidate
                    }

                    if (functionName != null) {
                        val hasComposable = annos.any { isComposableAnnotation(it.name) }
                        val previewAnnos = annos.filter { ann ->
                            isPreviewAnnotationName(ann.name, knownPreviewAnnotations)
                        }
                        val wrapperAnnos = annos.filter { ann ->
                            isPreviewWrapperAnnotation(ann.name)
                        }
                        val hasIgnore = annos.any { isIgnorePreviewAnnotation(it.name) }

                        if (hasComposable && previewAnnos.isNotEmpty()) {
                            if (hasIgnore) {
                                ignoredPreviews.add(
                                    IgnoredPreviewEntry(
                                        file = filePath,
                                        packageName = packageName,
                                        functionName = functionName,
                                        line = funLine,
                                    ),
                                )
                            } else if (braceDepth > 0) {
                                diagnostics.add(
                                    Diagnostic(
                                        severity = DiagnosticSeverity.WARNING,
                                        code = "NON_TOP_LEVEL_PREVIEW",
                                        file = filePath,
                                        line = funLine,
                                        message = "Preview function '$functionName' is not top-level and cannot be wrapped.",
                                    ),
                                )
                            } else if (hasTypeParameters) {
                                diagnostics.add(
                                    Diagnostic(
                                        severity = DiagnosticSeverity.WARNING,
                                        code = "GENERIC_PREVIEW_UNSUPPORTED",
                                        file = filePath,
                                        line = funLine,
                                        message = "Generic preview function '$functionName' is not supported for screenshot wrapper generation.",
                                    ),
                                )
                            } else if (isExtension) {
                                diagnostics.add(
                                    Diagnostic(
                                        severity = DiagnosticSeverity.WARNING,
                                        code = "EXTENSION_PREVIEW_UNSUPPORTED",
                                        file = filePath,
                                        line = funLine,
                                        message = "Extension preview function '$functionName' is not supported for screenshot wrapper generation.",
                                    ),
                                )
                            } else {
                                val privateMod = mods.firstOrNull { it.text == "private" }
                                val isPrivate = privateMod != null
                                val isInternal = mods.any { it.text == "internal" }

                                val paramTokens = if (peekToken()?.type == TokenType.LPAREN) {
                                    i++ // skip (
                                    val collected = mutableListOf<Token>()
                                    var parenCount = 1
                                    while (i < tokens.size && parenCount > 0) {
                                        val t = tokens[i]
                                        if (t.type == TokenType.LPAREN) {
                                            parenCount++
                                        } else if (t.type == TokenType.RPAREN) {
                                            parenCount--
                                        }
                                        if (parenCount > 0) {
                                            collected.add(t)
                                        }
                                        i++
                                    }
                                    collected
                                } else {
                                    emptyList()
                                }

                                val paramResult = parseParameters(paramTokens, functionName, funLine)
                                if (paramResult.isValid) {
                                    previewFunctions.add(
                                        PreviewFunctionInfo(
                                            name = functionName,
                                            packageName = packageName,
                                            filePath = filePath,
                                            isPrivate = isPrivate,
                                            isInternal = isInternal,
                                            previewAnnotations = previewAnnos + wrapperAnnos,
                                            previewParameter = paramResult.previewParameter,
                                            line = funLine,
                                            privateModifierStartOffset = privateMod?.startOffset,
                                            privateModifierEndOffset = privateMod?.endOffset,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    if (token.text == ";") {
                        clearPending()
                    }
                    i++
                }
            }
        }
    }

    private data class ParameterParseResult(
        val isValid: Boolean,
        val previewParameter: PreviewParameterInfo? = null,
    )

    private fun parseParameters(
        paramTokens: List<Token>,
        functionName: String,
        funLine: Int,
    ): ParameterParseResult {
        if (paramTokens.isEmpty()) return ParameterParseResult(isValid = true)

        val segments = splitTopLevelCommas(paramTokens)
        val previewParams = mutableListOf<Pair<Int, PreviewParameterInfo>>()

        segments.forEachIndexed { segIndex, segment ->
            if (segment.isEmpty()) return@forEachIndexed
            val previewParamAnnoIndex = segment.indexOfFirst { tok ->
                tok.type == TokenType.ANNOTATION && isPreviewParameterAnnotation(tok.text)
            }
            val hasDefault = hasTopLevelEquals(segment)

            if (previewParamAnnoIndex >= 0) {
                val annotationText = normalizePreviewParameterAnnotation(segment[previewParamAnnoIndex].text)
                val colonIndex = findTopLevelColon(segment)
                if (colonIndex > 0) {
                    val nameToken = segment.subList(0, colonIndex).lastOrNull {
                        it.type == TokenType.IDENTIFIER || it.type == TokenType.MODIFIER
                    }
                    if (nameToken != null) {
                        val typeTokens = mutableListOf<Token>()
                        var angleCount = 0
                        var parenCount = 0
                        for (idx in (colonIndex + 1) until segment.size) {
                            val tok = segment[idx]
                            if (tok.text == "<") angleCount++
                            if (tok.text == ">") angleCount--
                            if (tok.type == TokenType.LPAREN) parenCount++
                            if (tok.type == TokenType.RPAREN) parenCount--
                            if (tok.text == "=" && angleCount == 0 && parenCount == 0) break
                            typeTokens.add(tok)
                        }
                        val paramType = formatTypeTokens(typeTokens)
                        previewParams.add(
                            segIndex to PreviewParameterInfo(
                                name = nameToken.text,
                                type = paramType,
                                annotationText = annotationText,
                                useNamedArg = segIndex > 0,
                            ),
                        )
                    }
                }
            } else if (!hasDefault) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "REQUIRED_PARAMETER_UNSUPPORTED",
                        file = filePath,
                        line = funLine,
                        message = "Preview function '$functionName' has a required non-@PreviewParameter argument and cannot be wrapped.",
                    ),
                )
                return ParameterParseResult(isValid = false)
            }
        }

        if (previewParams.size > 1) {
            diagnostics.add(
                Diagnostic(
                    severity = DiagnosticSeverity.WARNING,
                    code = "MULTIPLE_PREVIEW_PARAMETERS_UNSUPPORTED",
                    file = filePath,
                    line = funLine,
                    message = "Preview function '$functionName' declares multiple @PreviewParameter arguments, which is not supported.",
                ),
            )
            return ParameterParseResult(isValid = false)
        }

        return ParameterParseResult(isValid = true, previewParameter = previewParams.firstOrNull()?.second)
    }

    private fun splitTopLevelCommas(tokens: List<Token>): List<List<Token>> {
        val result = mutableListOf<List<Token>>()
        val current = mutableListOf<Token>()
        var parenDepth = 0
        var angleDepth = 0
        var bracketDepth = 0

        for (tok in tokens) {
            when (tok.text) {
                "(" -> parenDepth++
                ")" -> if (parenDepth > 0) parenDepth--
                "<" -> angleDepth++
                ">" -> if (angleDepth > 0) angleDepth--
                "[" -> bracketDepth++
                "]" -> if (bracketDepth > 0) bracketDepth--
            }
            if (tok.text == "," && parenDepth == 0 && angleDepth == 0 && bracketDepth == 0) {
                result.add(current.toList())
                current.clear()
            } else {
                current.add(tok)
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toList())
        }
        return result
    }

    private fun findTopLevelColon(tokens: List<Token>): Int {
        var parenDepth = 0
        var angleDepth = 0
        for (idx in tokens.indices) {
            val text = tokens[idx].text
            when (text) {
                "(" -> parenDepth++
                ")" -> if (parenDepth > 0) parenDepth--
                "<" -> angleDepth++
                ">" -> if (angleDepth > 0) angleDepth--
                ":" -> if (parenDepth == 0 && angleDepth == 0) return idx
            }
        }
        return -1
    }

    private fun hasTopLevelEquals(tokens: List<Token>): Boolean {
        var parenDepth = 0
        var angleDepth = 0
        for (tok in tokens) {
            when (tok.text) {
                "(" -> parenDepth++
                ")" -> if (parenDepth > 0) parenDepth--
                "<" -> angleDepth++
                ">" -> if (angleDepth > 0) angleDepth--
                "=" -> if (parenDepth == 0 && angleDepth == 0) return true
            }
        }
        return false
    }

    private fun formatTypeTokens(tokens: List<Token>): String {
        if (tokens.isEmpty()) return ""
        val sb = StringBuilder()
        for (idx in tokens.indices) {
            val text = tokens[idx].text
            val prev = if (idx > 0) tokens[idx - 1].text else null
            val needsSpace = prev != null &&
                prev != "." &&
                prev != "<" &&
                prev != "(" &&
                text != "." &&
                text != "<" &&
                text != ">" &&
                text != "?" &&
                text != "," &&
                text != ")"
            if (needsSpace) sb.append(' ')
            sb.append(text)
        }
        return sb.toString().trim()
    }

    private fun isPreviewParameterAnnotation(text: String): Boolean {
        val rawName = text.substringBefore('(').removePrefix("@")
        val normalized = if (rawName.contains(':')) rawName.substringAfter(':') else rawName
        return normalized == AnnotationNames.PREVIEW_PARAMETER ||
            normalized.endsWith(".${AnnotationNames.PREVIEW_PARAMETER}")
    }

    private fun normalizePreviewParameterAnnotation(text: String): String {
        val withoutAt = text.removePrefix("@")
        val colonIdx = withoutAt.indexOf(':')
        val parenIdx = withoutAt.indexOf('(')
        return if (colonIdx > 0 && (parenIdx == -1 || colonIdx < parenIdx)) {
            "@${withoutAt.substring(colonIdx + 1)}"
        } else {
            text
        }
    }

    private fun isComposableAnnotation(name: String): Boolean {
        val resolved = resolveExplicitOrAlias(name)
        if (resolved != null) {
            return resolved == AnnotationImports.COMPOSABLE_FQN
        }
        return name == AnnotationNames.COMPOSABLE || name.endsWith(".${AnnotationNames.COMPOSABLE}")
    }

    private fun isIgnorePreviewAnnotation(name: String): Boolean {
        val resolved = resolveExplicitOrAlias(name)
        if (resolved != null) {
            return resolved == AnnotationImports.IGNORE_PREVIEW
        }
        return name == "IgnorePreview" || name.endsWith(".IgnorePreview")
    }

    private fun isPreviewWrapperAnnotation(name: String): Boolean {
        val resolved = resolveExplicitOrAlias(name)
        if (resolved != null) {
            return resolved == AnnotationImports.PREVIEW_WRAPPER ||
                resolved == AnnotationImports.KMP_PREVIEW_WRAPPER
        }
        val wildcardMatches = imports.filter { it.endsWith(".*") }
        for (wildcardMatch in wildcardMatches) {
            val possibleQName = wildcardMatch.removeSuffix("*") + name
            if (possibleQName == AnnotationImports.PREVIEW_WRAPPER ||
                possibleQName == AnnotationImports.KMP_PREVIEW_WRAPPER
            ) {
                return true
            }
        }
        return name == AnnotationNames.PREVIEW_WRAPPER
    }

    private fun isPreviewAnnotationName(name: String, knownPreviewAnnotations: Set<String>): Boolean {
        val aliasedFqn = importAliases[name]
        if (aliasedFqn != null) {
            return isKnownPreviewFqn(aliasedFqn, knownPreviewAnnotations)
        }

        if (name.contains('.')) {
            return isKnownPreviewFqn(name, knownPreviewAnnotations)
        }

        val explicitImport = findExplicitImportForShortName(name)
        if (explicitImport != null) {
            return isKnownPreviewFqn(explicitImport, knownPreviewAnnotations)
        }

        if (knownPreviewAnnotations.contains(name)) return true
        if (packageName.isNotEmpty() && knownPreviewAnnotations.contains("$packageName.$name")) return true

        val wildcardMatches = imports.filter { it.endsWith(".*") }
        for (wildcardMatch in wildcardMatches) {
            val possibleQName = wildcardMatch.removeSuffix("*") + name
            if (isKnownPreviewFqn(possibleQName, knownPreviewAnnotations)) {
                return true
            }
        }

        return name == "Preview" || name == "PreviewLightDark"
    }

    private fun isKnownPreviewFqn(fqn: String, knownPreviewAnnotations: Set<String>): Boolean {
        return fqn == AnnotationImports.PREVIEW ||
            fqn == AnnotationImports.KMP_PREVIEW ||
            fqn == AnnotationImports.PREVIEW_LIGHT_DARK ||
            knownPreviewAnnotations.contains(fqn)
    }

    private fun resolveExplicitOrAlias(name: String): String? {
        importAliases[name]?.let { return it }
        if (name.contains('.')) return name
        return findExplicitImportForShortName(name)
    }

    private fun findExplicitImportForShortName(name: String): String? {
        return imports
            .asSequence()
            .filter { !it.endsWith(".*") && !it.contains(" as ") }
            .firstOrNull { it.endsWith(".$name") }
    }

    private companion object {
        val NON_DECLARATION_PREFIX_KEYWORDS = setOf("data", "sealed", "enum", "value", "inner")
    }
}
