package dev.wonderdesk.scribble

/**
 * Puts two edits of the same text together when they touch different lines: [base] is what both started from. Null when both changed
 * the same place, so the caller can keep both versions instead of losing one.
 */
fun mergeEdits(base: String, mine: String, theirs: String): String? {
    if (mine == theirs || theirs == base) return mine
    if (mine == base) return theirs
    val b = base.split("\n"); val m = mine.split("\n"); val t = theirs.split("\n")
    // The span of lines each side changed: everything between the lines that still match at the start and at the end.
    fun span(o: List<String>): Pair<Int, Int> {
        var s = 0; while (s < b.size && s < o.size && b[s] == o[s]) s++
        var e = 0; while (e < b.size - s && e < o.size - s && b[b.size - 1 - e] == o[o.size - 1 - e]) e++
        return s to b.size - e
    }
    val (ms, me) = span(m); val (ts, te) = span(t)
    fun changed(o: List<String>, s: Int, e: Int) = o.subList(s, o.size - (b.size - e))
    return when {
        me < ts || (me == ts && me > ms && te > ts) -> b.subList(0, ms) + changed(m, ms, me) + b.subList(me, ts) + changed(t, ts, te) + b.subList(te, b.size)
        te < ms || (te == ms && te > ts && me > ms) -> b.subList(0, ts) + changed(t, ts, te) + b.subList(te, ms) + changed(m, ms, me) + b.subList(me, b.size)
        else -> null
    }?.joinToString("\n")
}

/** Where a cursor at [at] in [old] belongs once the text has become [new]. */
fun moveCursor(old: String, new: String, at: Int): Int {
    var s = 0; val n = minOf(old.length, new.length)
    while (s < n && old[s] == new[s]) s++
    if (at <= s) return at.coerceAtMost(new.length)
    var e = 0; while (e < n - s && old[old.length - 1 - e] == new[new.length - 1 - e]) e++
    return if (at >= old.length - e) new.length - (old.length - at) else at.coerceAtMost(new.length - e)
}
