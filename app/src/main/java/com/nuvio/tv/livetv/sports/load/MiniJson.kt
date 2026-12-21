package com.nuvio.tv.livetv.sports.load

/**
 * Minimal zero-dependency JSON parser/writer that works identically on Android
 * and pure JVM unit tests without org.json or reflection.
 */
object MiniJson {

    private const val MAX_DEPTH = 64

    fun parse(input: String): Any? {
        val parser = Parser(input)
        val value = parser.parseValue(0)
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected trailing JSON content at index ${parser.pos}")
        }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(input: String): Map<String, Any?> {
        val result = parse(input)
        return result as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected JSON object")
    }

    @Suppress("UNCHECKED_CAST")
    fun parseArray(input: String): List<Any?> {
        val result = parse(input)
        return result as? List<Any?>
            ?: throw IllegalArgumentException("Expected JSON array")
    }

    fun stringify(value: Any?): String {
        val sb = StringBuilder(128)
        appendValue(sb, value)
        return sb.toString()
    }

    fun Map<String, Any?>.stringOrNull(key: String): String? {
        val v = this[key] ?: return null
        return when (v) {
            is String -> v.trim().ifEmpty { null }
            is Number, is Boolean -> v.toString()
            else -> null
        }
    }

    fun Map<String, Any?>.longOrDefault(key: String, default: Long): Long {
        val v = this[key] ?: return default
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: default
            else -> default
        }
    }

    fun Map<String, Any?>.intOrDefault(key: String, default: Int): Int {
        val v = this[key] ?: return default
        return when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }
    }

    fun Map<String, Any?>.boolOrDefault(key: String, default: Boolean): Boolean {
        val v = this[key] ?: return default
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> default
        }
    }

    fun Map<String, Any?>.stringList(key: String): List<String> {
        val list = this[key] as? List<*> ?: return emptyList()
        return list.mapNotNull { item ->
            (item as? String)?.trim()?.ifEmpty { null }
        }
    }

    private fun appendValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is String -> appendString(sb, value)
            is Boolean, is Int, is Long, is Double, is Float -> sb.append(value.toString())
            is Number -> sb.append(value.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendString(sb, k?.toString() ?: "")
                    sb.append(':')
                    appendValue(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendValue(sb, item)
                }
                sb.append(']')
            }
            else -> appendString(sb, value.toString())
        }
    }

    private fun appendString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (i in value.indices) {
            when (val c = value[i]) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        sb.append("\\u")
                        sb.append(c.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= s.length

        fun skipWhitespace() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) {
                throw IllegalArgumentException("JSON nesting exceeds $MAX_DEPTH")
            }
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of JSON at index $pos")
            return when (val c = s[pos]) {
                '{' -> parseObjectInternal(depth + 1)
                '[' -> parseArrayInternal(depth + 1)
                '"' -> parseStringInternal()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumberInternal()
                else -> throw IllegalArgumentException("Unexpected char '$c' at index $pos")
            }
        }

        private fun parseObjectInternal(depth: Int): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (pos >= s.length || s[pos] != '"') {
                    throw IllegalArgumentException("Expected object key string at index $pos")
                }
                val key = parseStringInternal()
                skipWhitespace()
                if (pos >= s.length || s[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after key at index $pos")
                }
                pos++
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArrayInternal(depth: Int): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                val value = parseValue(depth)
                list.add(value)
                skipWhitespace()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseStringInternal(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) throw IllegalArgumentException("Unterminated escape at end of JSON")
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) {
                                    throw IllegalArgumentException("Invalid \\u escape at index $pos")
                                }
                                val hex = s.substring(pos, pos + 4)
                                val codePoint = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid hex escape '$hex'")
                                sb.append(codePoint.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at index ${pos - 1}")
                        }
                    }
                    else -> {
                        if (c.code < 0x20) {
                            throw IllegalArgumentException("Unescaped control char at index ${pos - 1}")
                        }
                        sb.append(c)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (s.startsWith(literal, startIndex = pos)) {
                pos += literal.length
                return value
            }
            throw IllegalArgumentException("Expected '$literal' at index $pos")
        }

        private fun parseNumberInternal(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length || s[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at index $start")
            }
            if (s[pos] == '0') {
                pos++
            } else {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            var isFloating = false
            if (pos < s.length && s[pos] == '.') {
                isFloating = true
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction in number at index $start")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloating = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent in number at index $start")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloating) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }
    }
}
