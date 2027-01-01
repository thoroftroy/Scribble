package dev.wonderdesk.scribble

import org.junit.Assert.*
import org.junit.Test

class LongNoteTest {
    @Test fun findsHeadingsAndNotCode() {
        val text = "# One\ntext\n```\n# not a heading\n```\n### **Three**\n#tag\n####### seven"
        val h = headsOf(text)
        assertEquals(listOf("One", "Three"), h.map { it.text })
        assertEquals(listOf(1, 3), h.map { it.level })
        h.forEach { assertEquals('#', text[it.at]) }
        assertTrue(headsOf("").isEmpty())
    }

    @Test fun labelsNeverOverlapAndBigHeadingsWin() {
        val heads = listOf(Head("a", 2, 0), Head("b", 1, 10), Head("c", 3, 20), Head("d", 1, 30))
        val y = listOf(0f, 5f, 40f, 100f)
        val shown = fitting(heads, y, 20f)
        assertTrue(1 in shown && 3 in shown && 2 in shown)
        assertFalse("the smaller heading gives way", 0 in shown)
        shown.sorted().zipWithNext().forEach { (a, b) -> assertTrue(y[b] - y[a] >= 20f) }
    }

    @Test fun onlyLongNotesUseTheLongEditor() {
        assertFalse(isLong("short"))
        assertFalse(isLong("x".repeat(LONG_NOTE)))
        assertTrue(isLong("a line of text\n".repeat(2000)))
    }

    /** Opening a big file must not hang: its headings are looked for while you read. */
    @Test fun aBigFileIsReadQuickly() {
        val text = (1..20_000).joinToString("\n") { if (it % 50 == 0) "## Part $it" else "Line $it with **bold** words and a [link](https://example.org)" }
        val at = System.nanoTime(); val n = headsOf(text).size; val ms = (System.nanoTime() - at) / 1_000_000
        assertEquals(400, n); assertTrue("took $ms ms", ms < 1000)
    }
}
