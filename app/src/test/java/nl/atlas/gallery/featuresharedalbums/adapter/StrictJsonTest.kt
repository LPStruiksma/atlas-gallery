package nl.atlas.gallery.featuresharedalbums.adapter

import org.junit.Assert.*
import org.junit.Test

class StrictJsonTest {
    private fun parse(text: String) = StrictJson.decode(text.toByteArray(Charsets.UTF_8))

    private fun rejects(text: String) {
        try {
            parse(text)
            fail("Expected invalid JSON")
        } catch (_: JsonDecodeException) {
            // Deliberately do not print the response text.
        }
    }

    @Test fun rejectsAmbiguousAndIncompleteDocuments() {
        listOf(
            """{"a":1,"a":2}""",
            """{"outer":{"a":1,"\u0061":2}}""",
            """{"outer":[{"a":1,"a":1}]}""",
            """{} {}""", """{"a":1,}""", """[1,]""", """{a:1}""",
            """{"a":01}""", """{"a":1.}""", """{"a":1e}""",
            """{"a":NaN}""", """{"a":+1}""", """{"a":truex}""",
            """{"a":"\q"}""", """{"a":"\uD800"}""", """{"a":"\uDC00"}""",
            "{\"a\":\"\n\"}", "\uFEFF{}", ""
        ).forEach(::rejects)
    }

    @Test fun malformedUtf8IsNotReplacedWithACharacter() {
        try {
            StrictJson.decode(byteArrayOf(34, 0xC3.toByte(), 0x28, 34))
            fail("Expected malformed UTF-8 rejection")
        } catch (_: JsonDecodeException) {
        }
    }

    @Test fun valuesKeepExactTypesAndUnknownFields() {
        val value = parse("""{"principal":{"generation":9007199254740993},"extra":[null,true,"\uD83D\uDE00",-1.25e+2]}""") as JsonValue.Obj
        val principal = value.fields.getValue("principal") as JsonValue.Obj
        assertEquals(JsonValue.Num("9007199254740993"), principal.fields.getValue("generation"))
        val extra = value.fields.getValue("extra") as JsonValue.Arr
        assertEquals(listOf(JsonValue.Null, JsonValue.Bool(true), JsonValue.Str("😀"), JsonValue.Num("-1.25e+2")), extra.values)
        assertEquals(JsonValue.Str("1"), parse("\"1\""))
        assertEquals(JsonValue.Num("1"), parse("1"))
        assertEquals(JsonValue.Obj(emptyMap()), parse(" \t{}\r\n"))
    }

    @Test fun parseFailureDoesNotEchoInput() {
        val marker = "synthetic-private-marker"
        try {
            parse("{\"token\":\"$marker\"} trailing")
            fail("Expected trailing content rejection")
        } catch (error: JsonDecodeException) {
            assertFalse(error.toString().contains(marker))
        }
    }
}
