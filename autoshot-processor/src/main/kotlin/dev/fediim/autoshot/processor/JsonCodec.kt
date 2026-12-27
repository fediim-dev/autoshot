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

/**
 * Minimal, deterministic, zero-dependency JSON serializer and parser for AutoShot reports.
 */
object JsonCodec {

    fun stringify(value: Any?, pretty: Boolean = true): String {
        val sb = StringBuilder()
        writeValue(value, sb, pretty, indent = 0)
        return sb.toString()
    }

    fun parse(json: String): Any? {
        val parser = Parser(json)
        val result = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected trailing JSON content at index ${parser.pos}")
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(json: String): Map<String, Any?> {
        return parse(json) as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected top-level JSON object")
    }

    private fun writeValue(value: Any?, sb: StringBuilder, pretty: Boolean, indent: Int) {
        when (value) {
            null -> sb.append("null")

            is Boolean -> sb.append(value)

            is Number -> {
                if (value is Double && (value.isNaN() || value.isInfinite())) {
                    sb.append("null")
                } else if (value is Float && (value.isNaN() || value.isInfinite())) {
                    sb.append("null")
                } else {
                    sb.append(value.toString())
                }
            }

            is String -> writeString(value, sb)

            is Map<*, *> -> writeObject(value, sb, pretty, indent)

            is Iterable<*> -> writeArray(value.toList(), sb, pretty, indent)

            is Array<*> -> writeArray(value.toList(), sb, pretty, indent)

            else -> writeString(value.toString(), sb)
        }
    }

    private fun writeObject(map: Map<*, *>, sb: StringBuilder, pretty: Boolean, indent: Int) {
        if (map.isEmpty()) {
            sb.append("{}")
            return
        }
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(',')
            first = false
            if (pretty) {
                sb.append('\n')
                appendIndent(sb, indent + 2)
            }
            writeString(k.toString(), sb)
            sb.append(if (pretty) ": " else ":")
            writeValue(v, sb, pretty, indent + 2)
        }
        if (pretty) {
            sb.append('\n')
            appendIndent(sb, indent)
        }
        sb.append('}')
    }

    private fun writeArray(list: List<*>, sb: StringBuilder, pretty: Boolean, indent: Int) {
        if (list.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.append('[')
        list.forEachIndexed { index, item ->
            if (index > 0) sb.append(',')
            if (pretty) {
                sb.append('\n')
                appendIndent(sb, indent + 2)
            }
            writeValue(item, sb, pretty, indent + 2)
        }
        if (pretty) {
            sb.append('\n')
            appendIndent(sb, indent)
        }
        sb.append(']')
    }

    private fun writeString(str: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in str) {
            when (ch) {
                '"' -> sb.append("\\\"")

                '\\' -> sb.append("\\\\")

                '\b' -> sb.append("\\b")

                '\u000C' -> sb.append("\\f")

                '\n' -> sb.append("\\n")

                '\r' -> sb.append("\\r")

                '\t' -> sb.append("\\t")

                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private fun appendIndent(sb: StringBuilder, spaces: Int) {
        repeat(spaces) { sb.append(' ') }
    }

    private class Parser(private val input: String) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= input.length

        fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of JSON input")
            return when (val ch = input[pos]) {
                '{' -> parseObjectInternal()
                '[' -> parseArrayInternal()
                '"' -> parseStringInternal()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumberInternal()
                else -> throw IllegalArgumentException("Unexpected JSON character '$ch' at index $pos")
            }
        }

        private fun parseObjectInternal(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseStringInternal()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> pos++

                    peek('}') -> {
                        pos++
                        return map
                    }

                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArrayInternal(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when {
                    peek(',') -> pos++

                    peek(']') -> {
                        pos++
                        return list
                    }

                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseStringInternal(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()

                    '\\' -> {
                        if (isAtEnd()) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')

                            '\\' -> sb.append('\\')

                            '/' -> sb.append('/')

                            'b' -> sb.append('\b')

                            'f' -> sb.append('\u000C')

                            'n' -> sb.append('\n')

                            'r' -> sb.append('\r')

                            't' -> sb.append('\t')

                            'u' -> {
                                if (pos + 4 > input.length) {
                                    throw IllegalArgumentException("Incomplete unicode escape at index $pos")
                                }
                                val hex = input.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }

                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at index $pos")
                        }
                    }

                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumberInternal(): Number {
            val start = pos
            if (peek('-')) pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            val token = input.substring(start, pos)
            return if (isFloat) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }

        private fun <T> parseLiteral(literal: String, value: T): T {
            if (!input.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at index $pos")
            }
            pos += literal.length
            return value
        }

        private fun expect(ch: Char) {
            if (isAtEnd() || input[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at index $pos")
            }
            pos++
        }

        private fun peek(ch: Char): Boolean = pos < input.length && input[pos] == ch
    }
}
