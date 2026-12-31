package com.lingmou.aicamera.probe

/** Minimal JSON parser for unit tests only: validates that JsonWriter output is well-formed JSON. */
object MiniJson {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.readValue()
        reader.skipWhitespace()
        if (!reader.atEnd()) throw IllegalArgumentException("Trailing content at ${reader.position}")
        return value
    }

    private class Reader(private val text: String) {
        var position: Int = 0
            private set

        fun atEnd(): Boolean = position >= text.length

        fun skipWhitespace() {
            while (!atEnd() && text[position].isWhitespace()) position++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (atEnd()) throw IllegalArgumentException("Unexpected end of input")
            return when (val ch = text[position]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> {
                    if (ch == '-' || ch.isDigit()) readNumber() else throw IllegalArgumentException("Unexpected '$ch' at $position")
                }
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                position++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                val value = readValue()
                map[key] = value
                skipWhitespace()
                when (val ch = text[position]) {
                    ',' -> position++
                    '}' -> {
                        position++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $position but found '$ch'")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                position++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                when (val ch = text[position]) {
                    ',' -> position++
                    ']' -> {
                        position++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $position but found '$ch'")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw IllegalArgumentException("Unterminated string")
                val ch = text[position++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = text[position++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = text.substring(position, position + 4)
                                sb.append(hex.toInt(16).toChar())
                                position += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape \\$esc")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
        }

        private fun readNumber(): Number {
            val start = position
            if (text[position] == '-') position++
            while (!atEnd() && text[position].isDigit()) position++
            var isFloating = false
            if (!atEnd() && text[position] == '.') {
                isFloating = true
                position++
                while (!atEnd() && text[position].isDigit()) position++
            }
            if (!atEnd() && (text[position] == 'e' || text[position] == 'E')) {
                isFloating = true
                position++
                if (!atEnd() && (text[position] == '+' || text[position] == '-')) position++
                while (!atEnd() && text[position].isDigit()) position++
            }
            val raw = text.substring(start, position)
            return if (isFloating) raw.toDouble() else raw.toLong()
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, position)) throw IllegalArgumentException("Expected $literal at $position")
            position += literal.length
            return value
        }

        private fun expect(ch: Char) {
            if (atEnd() || text[position] != ch) throw IllegalArgumentException("Expected '$ch' at $position")
            position++
        }

        private fun peek(): Char = text[position]
    }
}
