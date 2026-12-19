package com.keyline.ime

/** [s] on one line without tabs, for a file. */
internal fun escape(s: String): String = buildString(s.length) {
    for (c in s) {
        when (c) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
    }
}

/** What [escape] was given. */
internal fun unescape(s: String): String = buildString(s.length) {
    var i = 0
    while (i < s.length) {
        var c = s[i++]
        if (c == '\\' && i < s.length) {
            c = when (val n = s[i++]) {
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                else -> n
            }
        }
        append(c)
    }
}
