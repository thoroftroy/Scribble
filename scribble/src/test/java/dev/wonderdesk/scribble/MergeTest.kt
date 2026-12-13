package dev.wonderdesk.scribble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MergeTest {
    private val base = "one\ntwo\nthree\nfour\nfive"
    @Test fun editsInDifferentPlacesAreBothKept() {
        assertEquals("ONE\ntwo\nthree\nfour\nfive\nsix", mergeEdits(base, "ONE\ntwo\nthree\nfour\nfive", "$base\nsix"))
        assertEquals("ONE\ntwo\nthree\nfour\nfive\nsix", mergeEdits(base, "$base\nsix", "ONE\ntwo\nthree\nfour\nfive"))
        assertEquals("one\nthree\nfour\nnew\nfive", mergeEdits(base, "one\nthree\nfour\nfive", "one\ntwo\nthree\nfour\nnew\nfive"))
    }
    @Test fun oneSidedEditsWin() {
        assertEquals("x", mergeEdits(base, "x", base)); assertEquals("x", mergeEdits(base, base, "x")); assertEquals("x", mergeEdits(base, "x", "x"))
    }
    @Test fun editsOfTheSamePlaceAreNotGuessed() {
        assertNull(mergeEdits(base, "one\nTWO\nthree\nfour\nfive", "one\n2\nthree\nfour\nfive"))
        assertNull(mergeEdits(base, "$base\nmine", "$base\ntheirs"))
        assertNull(mergeEdits("", "mine", "theirs"))
    }
    @Test fun cursorStaysWithItsText() {
        assertEquals(2, moveCursor("hello", "hello there", 2))
        assertEquals(9, moveCursor("hello", "new hello", 5))
        assertEquals(0, moveCursor("hello", "", 4))
    }
}
