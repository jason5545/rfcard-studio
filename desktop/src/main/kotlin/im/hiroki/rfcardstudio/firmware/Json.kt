package im.hiroki.rfcardstudio.firmware

/**
 * The little JSON the update server speaks: objects of strings out, any value in. Values read as Map, List, String,
 * Long or Double, Boolean and null.
 */
internal object Json {
    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> quote(value, out)
            is Boolean, is Int, is Long, is Double -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { i, (k, v) ->
                    if (i > 0) out.append(", ")
                    quote(k.toString(), out)
                    out.append(": ")
                    write(v, out)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) out.append(", ")
                    write(v, out)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("cannot write ${value::class.simpleName} as JSON")
        }
    }

    /** As Python's json.dumps quotes: non-ASCII as \uXXXX. */
    private fun quote(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' || c.code > 0x7E -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    fun read(text: String): Any? {
        val p = Parser(text)
        val value = p.value()
        p.space()
        if (p.at < text.length) throw IllegalArgumentException("JSON goes on after its value at ${p.at}")
        return value
    }

    private class Parser(val s: String) {
        var at = 0

        fun space() {
            while (at < s.length && s[at].isWhitespace()) at++
        }

        fun value(): Any? {
            space()
            if (at >= s.length) throw IllegalArgumentException("JSON ends early")
            return when (val c = s[at]) {
                '{' -> obj()
                '[' -> list()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("unexpected '$c' at $at")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, at)) throw IllegalArgumentException("unexpected text at $at")
            at += w.length
            return v
        }

        private fun number(): Any {
            val start = at
            while (at < s.length && (s[at].isDigit() || s[at] in "+-.eE")) at++
            val t = s.substring(start, at)
            return t.toLongOrNull() ?: t.toDouble()
        }

        private fun string(): String {
            at++
            val out = StringBuilder()
            while (true) {
                if (at >= s.length) throw IllegalArgumentException("JSON string not closed")
                val c = s[at++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        when (val e = s[at++]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000c')
                            'u' -> {
                                out.append(s.substring(at, at + 4).toInt(16).toChar())
                                at += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            at++
            val out = LinkedHashMap<String, Any?>()
            space()
            if (s[at] == '}') {
                at++
                return out
            }
            while (true) {
                space()
                val key = string()
                space()
                if (s[at++] != ':') throw IllegalArgumentException("':' expected at ${at - 1}")
                out[key] = value()
                space()
                when (s[at++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw IllegalArgumentException("',' or '}' expected at ${at - 1}")
                }
            }
        }

        private fun list(): List<Any?> {
            at++
            val out = ArrayList<Any?>()
            space()
            if (s[at] == ']') {
                at++
                return out
            }
            while (true) {
                out.add(value())
                space()
                when (s[at++]) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw IllegalArgumentException("',' or ']' expected at ${at - 1}")
                }
            }
        }
    }
}
