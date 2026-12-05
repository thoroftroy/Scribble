package dev.wonderdesk.scribble

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient

/** Turns a note's Markdown into a plain, printable web page: headings, emphasis, lists, task boxes, tables, quotes and code. */
object NoteHtml {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val RX_CODE = Regex("`([^`\n]+)`")
    private val RX_BOLD = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")
    private val RX_ITALIC = Regex("(?<![*\\w])\\*([^*\n]+)\\*(?!\\*)|(?<![_\\w])_([^_\n]+)_(?![_\\w])")
    private val RX_STRIKE = Regex("~~(.+?)~~")
    private val RX_MARK = Regex("==(.+?)==")
    private val RX_IMG = Regex("!\\[([^\\]]*)\\]\\(([^)]+)\\)")
    private val RX_LINK = Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)")
    private val RX_WIKI = Regex("!?\\[\\[([^\\]|#]+)(?:#[^\\]|]*)?(?:\\|([^\\]]+))?\\]\\]")
    private val RX_BULLET = Regex("^(\\s*)([-*+]|•)\\s+(.*)")
    private val RX_NUMBER = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)")
    private val RX_TASK = Regex("^\\s*(?:[-*+]\\s+\\[([ xX])\\]|([☐☑]))\\s+(.*)")
    private val RX_HEAD = Regex("^(#{1,6})\\s+(.*)")
    private val RX_RULE = Regex("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")

    /** Inline marks, on text that is already escaped. Code spans are kept apart so marks inside them stay literal. */
    fun inline(raw: String): String {
        val codes = ArrayList<String>()
        var s = RX_CODE.replace(raw) { codes += it.groupValues[1]; "\u0000${codes.size - 1}\u0000" }
        s = esc(s)
        s = RX_IMG.replace(s) { m -> if (m.groupValues[1].isNotBlank()) "<em>[${m.groupValues[1]}]</em>" else "" }
        s = RX_WIKI.replace(s) { m -> "<span class=wl>${m.groupValues[2].ifBlank { m.groupValues[1] }.trim()}</span>" }
        val hrefs = ArrayList<String>()
        s = RX_LINK.replace(s) { m -> hrefs += m.groupValues[2]; "<a href=\"\u0001${hrefs.size - 1}\u0001\">${m.groupValues[1]}</a>" }
        s = RX_BOLD.replace(s) { m -> "<strong>${m.groupValues[1].ifEmpty { m.groupValues[2] }}</strong>" }
        s = RX_ITALIC.replace(s) { m -> "<em>${m.groupValues[1].ifEmpty { m.groupValues[2] }}</em>" }
        s = RX_STRIKE.replace(s) { m -> "<del>${m.groupValues[1]}</del>" }
        s = RX_MARK.replace(s) { m -> "<mark>${m.groupValues[1]}</mark>" }
        s = Regex("\u0001(\\d+)\u0001").replace(s) { m -> hrefs[m.groupValues[1].toInt()] }
        return Regex("\u0000(\\d+)\u0000").replace(s) { m -> "<code>${esc(codes[m.groupValues[1].toInt()])}</code>" }
    }

    private fun cells(row: String) = row.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
    private fun isSep(row: String) = row.contains('-') && cells(row).all { it.matches(Regex(":?-{1,}:?")) }

    fun page(title: String, body: String): String {
        val out = StringBuilder()
        out.append("<!DOCTYPE html><html><head><meta charset=utf-8><title>").append(esc(title)).append("</title><style>")
        out.append("@page{margin:18mm 16mm}body{font-family:sans-serif;font-size:11pt;line-height:1.5;color:#111;margin:0}h1.t{font-size:20pt;margin:0 0 12pt}")
        out.append("h1{font-size:17pt}h2{font-size:14pt}h3,h4,h5,h6{font-size:12pt}table{border-collapse:collapse;margin:8pt 0}")
        out.append("td,th{border:1px solid #999;padding:3pt 7pt;vertical-align:top}th{background:#eee}blockquote{border-left:3pt solid #bbb;margin:6pt 0;padding-left:10pt;color:#444}")
        out.append("pre{background:#f3f3f3;padding:8pt;white-space:pre-wrap}code{background:#f3f3f3;padding:0 2pt}mark{background:#fff3a0}.wl{color:#3366aa}")
        out.append("ul.task{list-style:none;padding-left:4pt}li.done{color:#777;text-decoration:line-through}")
        out.append("</style></head><body>")
        // Notes often start with their own "# Title"; don't print the title twice.
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val repeats = firstLine.startsWith("# ") && firstLine.removePrefix("# ").trim().equals(title.trim(), ignoreCase = true)
        if (title.isNotBlank() && !repeats) out.append("<h1 class=t>").append(esc(title)).append("</h1>")
        val lines = body.replace("\r\n", "\n").split("\n")
        var i = 0
        var para = StringBuilder()
        fun flush() { if (para.isNotBlank()) out.append("<p>").append(inline(para.toString().trim()).replace("\n", "<br>")).append("</p>"); para = StringBuilder() }
        while (i < lines.size) {
            val l = lines[i]
            when {
                l.trimStart().startsWith("```") -> {
                    flush(); val code = StringBuilder(); i++
                    while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                    out.append("<pre>").append(esc(code.toString().trimEnd())).append("</pre>")
                }
                l.isBlank() -> flush()
                RX_HEAD.matches(l) -> { flush(); val m = RX_HEAD.find(l)!!; val n = m.groupValues[1].length; out.append("<h$n>").append(inline(m.groupValues[2])).append("</h$n>") }
                RX_RULE.matches(l) -> { flush(); out.append("<hr>") }
                l.contains('|') && i + 1 < lines.size && isSep(lines[i + 1]) -> {
                    flush(); out.append("<table><tr>"); cells(l).forEach { out.append("<th>").append(inline(it)).append("</th>") }; out.append("</tr>")
                    i += 2
                    while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                        out.append("<tr>"); cells(lines[i]).forEach { out.append("<td>").append(inline(it).replace(Regex("&lt;br\\s*/?&gt;"), "<br>")).append("</td>") }; out.append("</tr>"); i++
                    }
                    out.append("</table>"); continue
                }
                l.trimStart().startsWith(">") -> {
                    flush(); val q = ArrayList<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) { q += lines[i].trimStart().removePrefix(">").trimStart(); i++ }
                    out.append("<blockquote>").append(q.joinToString("<br>") { inline(it) }).append("</blockquote>"); continue
                }
                RX_TASK.matches(l) || RX_BULLET.matches(l) || RX_NUMBER.matches(l) -> {
                    flush()
                    val numbered = RX_NUMBER.matches(l) && !RX_TASK.matches(l)
                    val task = RX_TASK.matches(l)
                    out.append(if (numbered) "<ol>" else if (task) "<ul class=task>" else "<ul>")
                    while (i < lines.size) {
                        val t = RX_TASK.find(lines[i])
                        if (task && t != null) {
                            val done = t.groupValues[1].equals("x", true) || t.groupValues[2] == "☑"
                            out.append(if (done) "<li class=done>☑ " else "<li>☐ ").append(inline(t.groupValues[3])).append("</li>")
                        } else if (!task && numbered && RX_NUMBER.matches(lines[i])) out.append("<li>").append(inline(RX_NUMBER.find(lines[i])!!.groupValues[3])).append("</li>")
                        else if (!task && !numbered && RX_BULLET.matches(lines[i]) && !RX_TASK.matches(lines[i])) out.append("<li>").append(inline(RX_BULLET.find(lines[i])!!.groupValues[3])).append("</li>")
                        else break
                        i++
                    }
                    out.append(if (numbered) "</ol>" else "</ul>"); continue
                }
                else -> para.append(l).append('\n')
            }
            i++
        }
        flush()
        return out.append("</body></html>").toString()
    }
}

/** Opens Android's print screen for a note; it also offers Save as PDF. */
object NotePrinter {
    // The web view must live until printing has read it.
    private var holding: WebView? = null

    fun print(context: Context, title: String, body: String) {
        val name = title.ifBlank { "Note" }
        val web = WebView(context)
        holding = web
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = context.getSystemService(PrintManager::class.java) ?: return
                pm.print(name, view.createPrintDocumentAdapter(name), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
            }
        }
        web.loadDataWithBaseURL(null, NoteHtml.page(title, body), "text/html", "utf-8", null)
    }
}
