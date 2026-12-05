package dev.wonderdesk.scribble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test fun finds_wiki_links_without_alias_or_heading() {
        val n = Note(body = "See [[Groceries|list]] and [[Trip#Day 1]] and [[ plain ]]. Not [this](x).")
        assertEquals(setOf("groceries", "trip", "plain"), n.links)
    }

    @Test fun note_without_links_is_empty() {
        assertTrue(Note(body = "just text ".repeat(1000)).links.isEmpty())
    }

    /** 12-04 ANR: backlinks for the open note scanned every note on each save. Repeat scans must be cheap. */
    @Test fun backlink_scan_of_a_big_vault_is_fast_when_repeated() {
        val filler = "Some ordinary prose for a long note with no links at all. ".repeat(400)
        val vault = (0 until 600).map { i -> Note(title = "n$i", body = filler + if (i % 10 == 0) "[[Target]]" else "") }
        vault.forEach { it.links }   // first pass fills the cache
        val t0 = System.nanoTime()
        repeat(20) { assertEquals(60, vault.count { "target" in it.links }) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("20 cached scans took $ms ms", ms < 2000)
    }
}
