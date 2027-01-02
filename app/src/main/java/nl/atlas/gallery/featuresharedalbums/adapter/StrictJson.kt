package nl.atlas.gallery.featuresharedalbums.adapter

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

// Internal wire values, never public outcomes or diagnostics. Preserve exact
// number lexemes so identity generations cannot round through Double.
internal sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue {
        override fun toString() = "JsonObject"
    }
    data class Arr(val values: List<JsonValue>) : JsonValue {
        override fun toString() = "JsonArray"
    }
    data class Str(val value: String) : JsonValue {
        override fun toString() = "JsonString"
    }
    data class Num(val lexeme: String) : JsonValue {
        override fun toString() = "JsonNumber"
    }
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

// Never echo input in an exception. The adapter boundary must separately
// retain the raw nonsensitive response diagnostic and known sensitive values.
internal class JsonDecodeException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

internal object StrictJson {
    fun decode(bytes: ByteArray): JsonValue {
        val input = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            throw JsonDecodeException("Invalid UTF-8: " + error.javaClass.simpleName + ": " + error.message, error)
        }
        return Parser(input).document()
    }

    private class Parser(private val input: String) {
        private var pos = 0
        private fun error(reason: String): Nothing =
            throw JsonDecodeException("$reason at character $pos")
        private fun peek(): Char? = input.getOrNull(pos)
        private fun take(c: Char): Boolean {
            if (peek() != c) return false
            pos++
            return true
        }
        private fun expect(c: Char) {
            if (!take(c)) error("Expected '$c'")
        }
        private fun space() {
            while (true) {
                when (peek()) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }
        fun document(): JsonValue {
            space()
            val result = try {
                value()
            } catch (error: StackOverflowError) {
                throw JsonDecodeException("JSON nesting exceeds decoder stack at character $pos", error)
            }
            space()
            if (pos != input.length) error("Trailing content")
            return result
        }
        private fun value(): JsonValue {
            space()
            return when (peek()) {
                '{' -> obj()
                '[' -> arr()
                '"' -> JsonValue.Str(string())
                't' -> literal("true", JsonValue.Bool(true))
                'f' -> literal("false", JsonValue.Bool(false))
                'n' -> literal("null", JsonValue.Null)
                '-' -> number()
                else -> if (peek()?.let { it in '0'..'9' } == true) number()
                        else error("Expected JSON value")
            }
        }
        private fun literal(word: String, result: JsonValue): JsonValue {
            if (!input.startsWith(word, pos)) error("Invalid literal")
            pos += word.length
            return result
        }
        private fun obj(): JsonValue.Obj {
            expect('{')
            space()
            val fields = linkedMapOf<String, JsonValue>()
            if (take('}')) return JsonValue.Obj(fields)
            while (true) {
                space()
                if (peek() != '"') error("Expected object key")
                val key = string()
                if (fields.containsKey(key)) error("Duplicate object key")
                space()
                expect(':')
                fields[key] = value()
                space()
                if (take('}')) return JsonValue.Obj(fields)
                expect(',')
            }
        }
        private fun arr(): JsonValue.Arr {
            expect('[')
            space()
            val values = mutableListOf<JsonValue>()
            if (take(']')) return JsonValue.Arr(values)
            while (true) {
                values.add(value())
                space()
                if (take(']')) return JsonValue.Arr(values)
                expect(',')
            }
        }
        private fun digit(): Boolean {
            val c = peek() ?: return false
            if (c !in '0'..'9') return false
            pos++
            return true
        }
        private fun digits() {
            if (!digit()) error("Expected decimal digit")
            while (digit()) { }
        }
        private fun number(): JsonValue.Num {
            val start = pos
            take('-')
            if (take('0')) {
                if (peek()?.let { it in '0'..'9' } == true) error("Leading zero")
            } else {
                digits()
            }
            if (take('.')) digits()
            if (take('e') || take('E')) {
                if (!take('+')) take('-')
                digits()
            }
            return JsonValue.Num(input.substring(start, pos))
        }
        private fun hexUnit(): Char {
            var code = 0
            repeat(4) {
                val c = peek() ?: error("Incomplete Unicode escape")
                val n = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    in 'A'..'F' -> c - 'A' + 10
                    else -> error("Invalid Unicode escape")
                }
                pos++
                code = code * 16 + n
            }
            return code.toChar()
        }
        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = peek() ?: error("Unterminated string")
                pos++
                when {
                    c == '"' -> break
                    c == '\\' -> {
                        val escaped = peek() ?: error("Incomplete escape")
                        pos++
                        out.append(when (escaped) {
                            '"', '\\', '/' -> escaped
                            'b' -> '\b'
                            'f' -> '\u000C'
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            'u' -> hexUnit()
                            else -> error("Unknown string escape")
                        })
                    }
                    c.code < 0x20 -> error("Unescaped control character")
                    else -> out.append(c)
                }
            }
            var i = 0
            while (i < out.length) {
                val c = out[i++]
                if (c.isHighSurrogate()) {
                    if (i >= out.length || !out[i++].isLowSurrogate()) error("Unpaired high surrogate")
                } else if (c.isLowSurrogate()) {
                    error("Unpaired low surrogate")
                }
            }
            return out.toString()
        }
    }
}
