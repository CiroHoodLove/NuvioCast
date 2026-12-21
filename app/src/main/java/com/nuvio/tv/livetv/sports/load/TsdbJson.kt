package com.nuvio.tv.livetv.sports.load

/**
 * Pure-Kotlin JSON parser and writer for L3/L4 TSDB payloads and disk caches.
 * Runs identically on Android and plain JVM unit tests without org.json stubs.
 */
internal object TsdbJson {

    fun parseObject(raw: String): Map<String, Any?>? =
        (parse(raw) as? Map<*, *>)?.let { castObj(it) }

    fun parseArray(raw: String): List<Any?>? =
        parse(raw) as? List<*>

    fun parse(raw: String): Any? {
        if (raw.isBlank()) return null
        return runCatching {
            val p = Parser(raw)
            val v = p.readValue()
            p.skipWs()
            if (p.eof()) v else null
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    private fun castObj(m: Map<*, *>): Map<String, Any?> = m as Map<String, Any?>

    fun obj(v: Any?): Map<String, Any?>? = (v as? Map<*, *>)?.let { castObj(it) }

    fun arr(v: Any?): List<Any?>? = v as? List<*>

    fun str(m: Map<String, Any?>?, key: String): String? {
        val v = m?.get(key) ?: return null
        val s = v.toString().trim()
        return s.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    fun int(m: Map<String, Any?>?, key: String): Int? =
        when (val v = m?.get(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }

    fun long(m: Map<String, Any?>?, key: String): Long? =
        when (val v = m?.get(key)) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }

    fun bool(m: Map<String, Any?>?, key: String, default: Boolean = false): Boolean =
        when (val v = m?.get(key)) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> default
        }

    fun stringify(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean, is Int, is Long, is Double, is Float -> sb.append(value.toString())
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    write(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, item)
                }
                sb.append(']')
            }
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun eof(): Boolean = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun readValue(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("Unexpected EOF")
            return when (val c = s[i]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected char '$c' at $i")
            }
        }

        private fun readObject(): Map<String, Any?> {
            i++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return map
            }
            while (i < s.length) {
                skipWs()
                val key = readString()
                skipWs()
                if (i >= s.length || s[i] != ':') throw IllegalArgumentException("Expected ':' at $i")
                i++
                map[key] = readValue()
                skipWs()
                if (i < s.length && s[i] == ',') {
                    i++
                } else if (i < s.length && s[i] == '}') {
                    i++
                    return map
                } else {
                    throw IllegalArgumentException("Expected ',' or '}' at $i")
                }
            }
            throw IllegalArgumentException("Unterminated object")
        }

        private fun readArray(): List<Any?> {
            i++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') {
                i++
                return list
            }
            while (i < s.length) {
                list.add(readValue())
                skipWs()
                if (i < s.length && s[i] == ',') {
                    i++
                } else if (i < s.length && s[i] == ']') {
                    i++
                    return list
                } else {
                    throw IllegalArgumentException("Expected ',' or ']' at $i")
                }
            }
            throw IllegalArgumentException("Unterminated array")
        }

        private fun readString(): String {
            if (i >= s.length || s[i] != '"') throw IllegalArgumentException("Expected '\"' at $i")
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (i >= s.length) throw IllegalArgumentException("Unterminated escape")
                    when (val e = s[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) throw IllegalArgumentException("Bad unicode escape")
                            sb.append(s.substring(i, i + 4).toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun readLiteral(lit: String, value: Any?): Any? {
            if (!s.startsWith(lit, i)) throw IllegalArgumentException("Expected '$lit' at $i")
            i += lit.length
            return value
        }

        private fun readNumber(): Number {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var isFloat = false
            if (i < s.length && s[i] == '.') {
                isFloat = true
                i++
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isFloat = true
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val raw = s.substring(start, i)
            return if (isFloat) raw.toDouble() else (raw.toLongOrNull() ?: raw.toDouble())
        }
    }
}