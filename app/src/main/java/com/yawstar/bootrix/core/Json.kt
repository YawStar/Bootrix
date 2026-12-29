package com.yawstar.bootrix.core

/**
 * Just enough JSON to change one setting of ventoy.json and keep the rest.
 * Objects are maps in their written order; numbers are kept as written.
 */
object Json {
    class Raw(val text: String)

    fun parse(text: String): Any? {
        val s = text.removePrefix("\uFEFF")
        var at = 0
        fun bad(): Nothing = throw BootrixException("Not valid JSON")
        fun space() { while (at < s.length && s[at].isWhitespace()) at++ }
        fun take(c: Char): Boolean { space(); return if (at < s.length && s[at] == c) { at++; true } else false }
        fun string(): String {
            if (!take('"')) bad()
            val out = StringBuilder()
            while (at < s.length && s[at] != '"') {
                if (s[at] != '\\') { out.append(s[at++]); continue }
                val c = s.getOrNull(at + 1) ?: bad()
                at += 2
                when (c) {
                    'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r')
                    'b' -> out.append('\b'); 'f' -> out.append('\u000C')
                    'u' -> {
                        if (at + 4 > s.length) bad()
                        out.append((s.substring(at, at + 4).toIntOrNull(16) ?: bad()).toChar())
                        at += 4
                    }
                    '"', '\\', '/' -> out.append(c)
                    else -> bad()
                }
            }
            if (!take('"')) bad()
            return out.toString()
        }
        fun value(depth: Int): Any? {
            if (depth > 32) bad()
            space()
            return when (s.getOrNull(at)) {
                '{' -> {
                    at++
                    val map = LinkedHashMap<String, Any?>()
                    if (!take('}')) {
                        do {
                            val key = string()
                            if (!take(':')) bad()
                            map[key] = value(depth + 1)
                        } while (take(','))
                        if (!take('}')) bad()
                    }
                    map
                }
                '[' -> {
                    at++
                    val list = ArrayList<Any?>()
                    if (!take(']')) {
                        do list.add(value(depth + 1)) while (take(','))
                        if (!take(']')) bad()
                    }
                    list
                }
                '"' -> string()
                else -> {
                    val start = at
                    while (at < s.length && s[at] !in ",]}" && !s[at].isWhitespace()) at++
                    val word = s.substring(start, at)
                    if (word != "true" && word != "false" && word != "null" && word.toDoubleOrNull() == null) bad()
                    Raw(word)
                }
            }
        }
        val result = value(0)
        space()
        if (at != s.length) bad()
        return result
    }

    fun write(value: Any?, indent: String = ""): String {
        val inner = "$indent    "
        return when (value) {
            is Map<*, *> -> if (value.isEmpty()) "{}" else value.entries.joinToString(",\n", "{\n", "\n$indent}") {
                "$inner${quote(it.key as String)}: ${write(it.value, inner)}"
            }
            is List<*> -> if (value.isEmpty()) "[]" else value.joinToString(",\n", "[\n", "\n$indent]") {
                inner + write(it, inner)
            }
            is String -> quote(value)
            is Raw -> value.text
            else -> value.toString()
        }
    }

    private fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c == '\n' -> append("\\n")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
