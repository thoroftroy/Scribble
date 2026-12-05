package dev.wonderdesk.scribble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteHtmlTest {
    @Test fun inline_marks() {
        assertEquals("<strong>b</strong> <em>i</em> <del>s</del> <mark>h</mark> <code>a*b*c</code>", NoteHtml.inline("**b** *i* ~~s~~ ==h== `a*b*c`"))
    }

    @Test fun html_is_escaped_and_links_keep_underscores() {
        val h = NoteHtml.inline("<b>x</b> [site](https://a.b/some_long_path_here) [[Note|shown]]")
        assertTrue(h, h.startsWith("&lt;b&gt;x&lt;/b&gt;"))
        assertTrue(h, h.contains("<a href=\"https://a.b/some_long_path_here\">site</a>"))
        assertTrue(h, h.contains("<span class=wl>shown</span>"))
    }

    @Test fun page_structure() {
        val md = "# Head\n\nPara one\nline two\n\n- a\n- b\n\n1. x\n2. y\n\n- [ ] todo\n- [x] done\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n> quote\n\n```\ncode *raw*\n```"
        val h = NoteHtml.page("T", md)
        listOf("<h1>Head</h1>", "<p>Para one<br>line two</p>", "<ul><li>a</li><li>b</li></ul>", "<ol><li>x</li><li>y</li></ol>",
            "<li>☐ todo</li>", "<li class=done>☑ done</li>", "<th>A</th>", "<td>2</td>", "<blockquote>quote</blockquote>", "<pre>code *raw*</pre>")
            .forEach { assertTrue("missing $it in $h", h.contains(it)) }
        assertFalse(h.contains("|---|"))
    }

    @Test fun title_is_not_printed_twice() {
        assertFalse(NoteHtml.page("Garden", "# Garden\n\ntext").contains("<h1 class=t>"))
        assertTrue(NoteHtml.page("Garden", "# Plan\n\ntext").contains("<h1 class=t>Garden</h1>"))
    }
}
