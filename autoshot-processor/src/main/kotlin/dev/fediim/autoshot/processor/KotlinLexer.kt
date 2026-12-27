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

enum class TokenType {
    PACKAGE,
    IMPORT,
    ANNOTATION,
    FUN,
    IDENTIFIER,
    MODIFIER,
    DOT,
    LPAREN,
    RPAREN,
    LBRACE,
    RBRACE,
    OTHER,
}

data class Token(
    val type: TokenType,
    val text: String,
    val startOffset: Int = 0,
    val endOffset: Int = 0,
    val line: Int = 1,
)

class KotlinLexer(private val content: String) {
    private var index = 0
    private var line = 1

    fun tokenize(): List<Token> {
        val tokens = mutableListOf<Token>()
        while (index < content.length) {
            val char = content[index]
            when {
                char.isWhitespace() -> {
                    advance()
                }

                char == '/' && peek() == '/' -> {
                    advance(2)
                    while (index < content.length && content[index] != '\n') {
                        advance()
                    }
                }

                char == '/' && peek() == '*' -> {
                    advance(2)
                    var depth = 1
                    while (index < content.length && depth > 0) {
                        if (content[index] == '/' && peek() == '*') {
                            depth++
                            advance(2)
                        } else if (content[index] == '*' && peek() == '/') {
                            depth--
                            advance(2)
                        } else {
                            advance()
                        }
                    }
                }

                char == '"' -> {
                    val start = index
                    val startLine = line
                    consumeStringLiteral()
                    tokens.add(Token(TokenType.OTHER, content.substring(start, index), start, index, startLine))
                }

                char == '\'' -> {
                    val start = index
                    val startLine = line
                    consumeCharLiteral()
                    tokens.add(Token(TokenType.OTHER, content.substring(start, index), start, index, startLine))
                }

                char == '@' -> {
                    val start = index
                    val startLine = line
                    val isLabelSuffix = start > 0 && (
                        content[start - 1].isLetterOrDigit() ||
                            content[start - 1] == '_' ||
                            content[start - 1] == ')' ||
                            content[start - 1] == ']'
                        )
                    if (isLabelSuffix || !isIdentifierStart(peek())) {
                        advance()
                        tokens.add(Token(TokenType.OTHER, "@", start, index, startLine))
                    } else {
                        advance() // skip @
                        val annotationNameStart = index
                        while (index < content.length && (isIdentifierPart(content[index]) || content[index] == '.')) {
                            advance()
                        }
                        if (index < content.length && content[index] == ':') {
                            advance()
                            while (index < content.length && (isIdentifierPart(content[index]) || content[index] == '.')) {
                                advance()
                            }
                        }
                        val annotationName = content.substring(annotationNameStart, index)
                        var args = ""
                        val savedIndex = index
                        val savedLine = line
                        skipWhitespace()
                        if (index < content.length && content[index] == '(') {
                            val argsStart = index
                            advance()
                            var parenCount = 1
                            while (index < content.length && parenCount > 0) {
                                val c = content[index]
                                when {
                                    c == '(' -> {
                                        parenCount++
                                        advance()
                                    }

                                    c == ')' -> {
                                        parenCount--
                                        advance()
                                    }

                                    c == '"' -> consumeStringLiteral()

                                    c == '\'' -> consumeCharLiteral()

                                    c == '/' && peek() == '/' -> {
                                        advance(2)
                                        while (index < content.length && content[index] != '\n') {
                                            advance()
                                        }
                                    }

                                    c == '/' && peek() == '*' -> {
                                        advance(2)
                                        var depth = 1
                                        while (index < content.length && depth > 0) {
                                            if (content[index] == '/' && peek() == '*') {
                                                depth++
                                                advance(2)
                                            } else if (content[index] == '*' && peek() == '/') {
                                                depth--
                                                advance(2)
                                            } else {
                                                advance()
                                            }
                                        }
                                    }

                                    else -> advance()
                                }
                            }
                            args = content.substring(argsStart, index)
                        } else {
                            index = savedIndex
                            line = savedLine
                        }
                        tokens.add(Token(TokenType.ANNOTATION, "@$annotationName$args", start, index, startLine))
                    }
                }

                char == '.' -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.DOT, ".", start, index, startLine))
                }

                char == '(' -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.LPAREN, "(", start, index, startLine))
                }

                char == ')' -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.RPAREN, ")", start, index, startLine))
                }

                char == '{' -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.LBRACE, "{", start, index, startLine))
                }

                char == '}' -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.RBRACE, "}", start, index, startLine))
                }

                isIdentifierStart(char) -> {
                    val start = index
                    val startLine = line
                    while (index < content.length && isIdentifierPart(content[index])) {
                        advance()
                    }
                    val word = content.substring(start, index)
                    val type = when (word) {
                        "package" -> TokenType.PACKAGE
                        "import" -> TokenType.IMPORT
                        "fun" -> TokenType.FUN
                        in MODIFIERS -> TokenType.MODIFIER
                        else -> TokenType.IDENTIFIER
                    }
                    tokens.add(Token(type, word, start, index, startLine))
                }

                else -> {
                    val start = index
                    val startLine = line
                    advance()
                    tokens.add(Token(TokenType.OTHER, char.toString(), start, index, startLine))
                }
            }
        }
        return tokens
    }

    private fun consumeStringLiteral() {
        if (peek(1) == '"' && peek(2) == '"') {
            advance(3)
            while (index < content.length && !(content[index] == '"' && peek(1) == '"' && peek(2) == '"')) {
                advance()
            }
            if (index < content.length) advance(3)
        } else {
            advance()
            while (index < content.length && content[index] != '"') {
                if (content[index] == '\\') {
                    advance()
                }
                if (index < content.length) {
                    advance()
                }
            }
            if (index < content.length) advance()
        }
    }

    private fun consumeCharLiteral() {
        advance()
        while (index < content.length && content[index] != '\'') {
            if (content[index] == '\\') {
                advance()
            }
            if (index < content.length) {
                advance()
            }
        }
        if (index < content.length) advance()
    }

    private fun advance(count: Int = 1) {
        repeat(count) {
            if (index < content.length) {
                if (content[index] == '\n') {
                    line++
                }
                index++
            }
        }
    }

    private fun isIdentifierStart(c: Char) = c == '_' || c.isLetter()

    private fun isIdentifierPart(c: Char) = c == '_' || c.isLetterOrDigit()

    private fun peek(offset: Int = 1): Char {
        return if (index + offset < content.length) content[index + offset] else '\u0000'
    }

    private fun skipWhitespace() {
        while (index < content.length && content[index].isWhitespace()) {
            advance()
        }
    }

    private companion object {
        val MODIFIERS = setOf(
            "private",
            "internal",
            "public",
            "protected",
            "inline",
            "suspend",
            "open",
            "override",
            "final",
            "abstract",
            "expect",
            "actual",
            "operator",
            "infix",
            "tailrec",
            "external",
        )
    }
}
