package com.lingmou.aicamera.probe

import org.junit.Assert.assertEquals
import org.junit.Test

class JsonWriterTest {
    @Test
    fun escapesQuotesBackslashesAndControlCharacters() {
        val input = "a\"b\\c\n\t\u0001"
        assertEquals("\"a\\\"b\\\\c\\n\\t\\u0001\"", JsonWriter.escapeString(input))
        assertEquals("\"\\u0001\"", JsonWriter.escapeString("\u0001"))
        assertEquals("\"line1\\nline2\"", JsonWriter.escapeString("line1\nline2"))
    }

    @Test
    fun prettyFormatsNestedStructures() {
        val value = linkedMapOf<String, Any?>(
            "a" to 1,
            "b" to listOf(null, true, "x"),
            "c" to linkedMapOf("d" to 2.5),
        )
        val expected = """
            {
              "a": 1,
              "b": [
                null,
                true,
                "x"
              ],
              "c": {
                "d": 2.5
              }
            }
        """.trimIndent()
        assertEquals(expected, JsonWriter.pretty(value))
    }

    @Test
    fun nonFiniteNumbersSerializeAsNull() {
        val value = linkedMapOf<String, Any?>("a" to Float.NaN, "b" to Double.POSITIVE_INFINITY, "c" to 3.5f)
        assertEquals("{\"a\":null,\"b\":null,\"c\":3.5}", JsonWriter.compact(value))
    }

    @Test
    fun compactHandlesEmptyContainers() {
        assertEquals("{}", JsonWriter.compact(emptyMap<String, Any?>()))
        assertEquals("[]", JsonWriter.compact(emptyList<Any?>()))
        assertEquals("{\"a\":[]}", JsonWriter.compact(linkedMapOf<String, Any?>("a" to emptyList<Any?>())))
    }

    @Test
    fun nullMapValuesAreWrittenExplicitly() {
        val value = linkedMapOf<String, Any?>("present" to null, "text" to "not_reported")
        assertEquals("{\"present\":null,\"text\":\"not_reported\"}", JsonWriter.compact(value))
    }
}
