package com.lingmou.aicamera.probe

/**
 * Minimal dependency-free JSON serializer used to keep report generation testable on the JVM.
 * Supports null, String, Boolean, Int, Long, Float, Double, Map<String, *> and Iterable<*>.
 */
object JsonWriter {
    fun pretty(value: Any?): String {
        val out = StringBuilder()
        appendValue(out, value, 0, pretty = true)
        return out.toString()
    }

    fun compact(value: Any?): String {
        val out = StringBuilder()
        appendValue(out, value, 0, pretty = false)
        return out.toString()
    }

    fun escapeString(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        out.append("\\u")
                        out.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        out.append('"')
        return out.toString()
    }

    private fun appendValue(out: StringBuilder, value: Any?, indent: Int, pretty: Boolean) {
        when (value) {
            null -> out.append("null")
            is String -> out.append(escapeString(value))
            is Boolean -> out.append(value.toString())
            is Int -> out.append(value.toString())
            is Long -> out.append(value.toString())
            is Short -> out.append(value.toString())
            is Byte -> out.append(value.toString())
            is Float -> appendDouble(out, value.toDouble())
            is Double -> appendDouble(out, value)
            is Map<*, *> -> appendMap(out, value, indent, pretty)
            is Iterable<*> -> appendIterable(out, value, indent, pretty)
            is Array<*> -> appendIterable(out, value.asList(), indent, pretty)
            else -> out.append(escapeString(value.toString()))
        }
    }

    private fun appendDouble(out: StringBuilder, value: Double) {
        if (value.isNaN() || value.isInfinite()) {
            out.append("null")
        } else {
            out.append(value.toString())
        }
    }

    private fun appendMap(out: StringBuilder, map: Map<*, *>, indent: Int, pretty: Boolean) {
        if (map.isEmpty()) {
            out.append("{}")
            return
        }
        out.append('{')
        var first = true
        for ((rawKey, rawValue) in map) {
            if (!first) out.append(',')
            first = false
            val key = rawKey?.toString() ?: "null"
            if (pretty) {
                out.append('\n')
                appendIndent(out, indent + 1)
            }
            out.append(escapeString(key))
            out.append(':')
            if (pretty) out.append(' ')
            appendValue(out, rawValue, indent + 1, pretty)
        }
        if (pretty) {
            out.append('\n')
            appendIndent(out, indent)
        }
        out.append('}')
    }

    private fun appendIterable(out: StringBuilder, values: Iterable<*>, indent: Int, pretty: Boolean) {
        val list = values.toList()
        if (list.isEmpty()) {
            out.append("[]")
            return
        }
        out.append('[')
        for ((index, item) in list.withIndex()) {
            if (index > 0) out.append(',')
            if (pretty) {
                out.append('\n')
                appendIndent(out, indent + 1)
            }
            appendValue(out, item, indent + 1, pretty)
        }
        if (pretty) {
            out.append('\n')
            appendIndent(out, indent)
        }
        out.append(']')
    }

    private fun appendIndent(out: StringBuilder, level: Int) {
        repeat(level) { out.append("  ") }
    }
}
