package dev.wonderdesk.scribble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.SpanWatcher
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The editor for long notes. The usual one lays out the whole note again at every letter, which took longer than a letter in a file of
 * some pages. This one only lays out the paragraph that changed, and only draws what is on the screen.
 */

/** From here on a note opens in this editor. */
const val LONG_NOTE = 9_000
/** Longer than this it is shown without formatting: the marks alone would take seconds to work out. */
private const val STYLED_UP_TO = 1_500_000

/** Whether a note is long for the usual editor, which takes the pieces between tables one by one. */
fun isLong(text: String) = text.length > LONG_NOTE && (text.length > 60_000 || splitSegments(text).let { s -> s.none { it.table } || s.any { !it.table && it.end - it.start > LONG_NOTE } })

/** How one stretch of text looks. */
class Look(val style: SpanStyle, private val base: Float) : MetricAffectingSpan() {
    private fun on(p: TextPaint) {
        if (style.fontSize.isSpecified) p.textSize = p.textSize * style.fontSize.value / base
        val bold = (style.fontWeight?.weight ?: 400) >= 500; val italic = style.fontStyle == FontStyle.Italic; val mono = style.fontFamily == FontFamily.Monospace
        if (bold || italic || mono) { val was = p.typeface?.style ?: 0; p.typeface = Typeface.create(if (mono) Typeface.MONOSPACE else p.typeface ?: Typeface.DEFAULT, was or (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)) }
    }
    override fun updateMeasureState(p: TextPaint) = on(p)
    override fun updateDrawState(p: TextPaint) {
        on(p)
        if (style.color.isSpecified) p.color = style.color.toArgb()
        if (style.background.isSpecified) p.bgColor = style.background.toArgb()
        style.textDecoration?.let { if (TextDecoration.LineThrough in it) p.isStrikeThruText = true; if (TextDecoration.Underline in it) p.isUnderlineText = true }
    }
}

/**
 * Text with thousands of [Look]s that can still be typed in. When a letter goes in, Android tells everyone who watches the text about every
 * stretch further down that moved, and the layout answers each of those by laying out that paragraph again: a second or more for one letter
 * in a long note. They only moved, so nobody needs to hear it; the paragraph that did change is laid out because its text changed.
 * (Android's emoji library keeps its own spans quiet in the same way.)
 */
internal class QuickText(text: CharSequence) : SpannableStringBuilder(text) {
    private class Quiet(val to: SpanWatcher, val off: () -> Boolean) : SpanWatcher, TextWatcher {
        override fun onSpanAdded(t: Spannable?, what: Any?, a: Int, b: Int) = to.onSpanAdded(t, what, a, b)
        override fun onSpanRemoved(t: Spannable?, what: Any?, a: Int, b: Int) = to.onSpanRemoved(t, what, a, b)
        override fun onSpanChanged(t: Spannable?, what: Any?, a: Int, b: Int, c: Int, d: Int) { if (!(what is Look && off())) to.onSpanChanged(t, what, a, b, c, d) }
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { (to as? TextWatcher)?.beforeTextChanged(s, a, b, c) }
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { (to as? TextWatcher)?.onTextChanged(s, a, b, c) }
        override fun afterTextChanged(s: Editable?) { (to as? TextWatcher)?.afterTextChanged(s) }
    }
    // SpannableStringBuilder's own constructor already calls the methods below.
    private var quiets: ArrayList<Quiet>? = null
    private var typing = 0
    private fun own(what: Any?): Any? = quiets?.firstOrNull { it.to === what } ?: what
    /** Someone looking for a watcher of their own, by its class. */
    private fun watcher(kind: Class<*>?) = kind != null && kind != SpanWatcher::class.java && SpanWatcher::class.java.isAssignableFrom(kind)

    override fun setSpan(what: Any?, start: Int, end: Int, flags: Int) {
        if (what is SpanWatcher && what !is Quiet) {
            val q = quiets?.firstOrNull { it.to === what } ?: Quiet(what) { typing > 0 }.also { (quiets ?: ArrayList<Quiet>().also { l -> quiets = l }).add(it) }
            super.setSpan(q, start, end, flags)
        } else super.setSpan(what, start, end, flags)
    }
    override fun removeSpan(what: Any?) { val o = own(what); super.removeSpan(o); if (o is Quiet) quiets?.remove(o) }
    override fun getSpanStart(what: Any?) = super.getSpanStart(own(what))
    override fun getSpanEnd(what: Any?) = super.getSpanEnd(own(what))
    override fun getSpanFlags(what: Any?) = super.getSpanFlags(own(what))
    override fun nextSpanTransition(start: Int, limit: Int, kind: Class<*>?) = super.nextSpanTransition(start, limit, if (watcher(kind)) Quiet::class.java else kind)
    @Suppress("UNCHECKED_CAST")
    override fun <T : Any?> getSpans(start: Int, end: Int, kind: Class<T>?): Array<T> {
        if (!watcher(kind)) return super.getSpans(start, end, kind)
        val mine = super.getSpans(start, end, Quiet::class.java).map { it.to }.filter { kind!!.isInstance(it) }
        return (java.lang.reflect.Array.newInstance(kind!!, mine.size) as Array<Any?>).also { a -> mine.forEachIndexed { i, x -> a[i] = x } } as Array<T>
    }
    override fun replace(start: Int, end: Int, tb: CharSequence?, tbstart: Int, tbend: Int): SpannableStringBuilder { typing++; try { return super.replace(start, end, tb, tbstart, tbend) } finally { typing-- } }
}

/** The whole note with its looks. Slow for long ones, so away from the screen. */
private fun dressed(text: String, live: LiveMarkdown?, base: Float): CharSequence {
    val out = QuickText(text)
    if (live != null && text.length <= STYLED_UP_TO) for (r in live.style(text, all = true).spanStyles) if (r.end > r.start) out.setSpan(Look(r.item, base), r.start, r.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return out
}

class LongEditorState {
    internal var pane: Pane? = null
    var at by mutableIntStateOf(0); internal set
    var max by mutableIntStateOf(0); internal set
    var high by mutableIntStateOf(0); internal set
    fun to(y: Int) { pane?.let { it.hold = -1; it.scrollTo(0, y) } }
    /** How far down the note a place in the text is, from 0 to 1. */
    fun where(offset: Int): Float { val p = pane ?: return 0f; val l = p.text.layout ?: return 0f
        return if (max <= 0) 0f else ((p.text.top + l.getLineTop(l.getLineForOffset(offset.coerceIn(0, p.text.length())))).toFloat() / max).coerceIn(0f, 1f) }
    /** Coming back from another app: stays where you were, whatever the keyboard and the focus do on the way. */
    fun holdHere() { pane?.let { it.hold = it.scrollY } }
}

@SuppressLint("AppCompatCustomView", "ViewConstructor")
internal class Lines(c: Context) : EditText(c) {
    var ruled = 0; var step = 0f
    var moved: (Int, Int) -> Unit = { _, _ -> }
    private val ink = Paint().apply { strokeWidth = 1.5f }
    override fun onSelectionChanged(a: Int, b: Int) { super.onSelectionChanged(a, b); @Suppress("UNNECESSARY_SAFE_CALL") moved?.invoke(a, b) }
    override fun onDraw(canvas: Canvas) {
        val l = layout
        if (ruled != 0 && l != null) {
            ink.color = ruled
            val clip = canvas.clipBounds; val first = l.getLineForVertical(clip.top); val last = l.getLineForVertical(clip.bottom)
            for (i in first..last) { val y = l.getLineBottom(i) - 2f; canvas.drawLine(0f, y, width.toFloat(), y, ink) }
            if (last == l.lineCount - 1) { var y = l.getLineBottom(last) - 2f + step; while (y < minOf(height, clip.bottom + 2)) { canvas.drawLine(0f, y, width.toFloat(), y, ink); y += step } }
        }
        super.onDraw(canvas)
    }
}

@SuppressLint("ViewConstructor")
internal class Pane(c: Context, val state: LongEditorState) : ScrollView(c) {
    val text = Lines(c)
    val above = ComposeView(c); val below = ComposeView(c)
    private val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    /** The place to stay at until someone touches the page (-1: none). */
    var hold = -1
    var live: LiveMarkdown? = null; var base = 16f
    var edited: (TextFieldValue) -> TextFieldValue = { it }
    /** What both sides agree on. */
    var known = TextFieldValue(""); var mine = false; var ready = false
    private var from = 0; private var until = 0; private var fenced = false

    init {
        isFillViewport = true; isVerticalScrollBarEnabled = false; clipToPadding = false
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        column.addView(above, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(below, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        text.setEditableFactory(object : Editable.Factory() { override fun newEditable(source: CharSequence): Editable = source as? QuickText ?: QuickText(source) })
        text.background = null; text.setPadding(0, 0, 0, 0); text.gravity = Gravity.TOP or Gravity.START
        text.setHorizontallyScrolling(false); text.isSaveEnabled = false
        text.moved = { a, b -> if (!mine && ready && a >= 0 && (known.selection.start != a || known.selection.end != b) && known.text.length == text.length()) { known = known.copy(selection = TextRange(a, b)); put(edited(known)) } }
        text.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) { fenced = s.subSequence(start, start + count).contains('`') }
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) { from = start; until = start + count; fenced = fenced || s.subSequence(start, start + count).contains('`') }
            override fun afterTextChanged(e: Editable) {
                if (!ready) return
                restyle(e)
                if (mine) return
                hold = -1
                known = TextFieldValue(e.toString(), TextRange(text.selectionStart.coerceAtLeast(0), text.selectionEnd.coerceAtLeast(0)))
                put(edited(known))
            }
        })
    }

    /** Gives the lines that changed their looks again, and leaves the others alone. */
    private fun restyle(e: Editable) {
        val l = live ?: return
        if (e.length > STYLED_UP_TO) return
        var a = from.coerceAtMost(e.length); while (a > 0 && e[a - 1] != '\n') a--
        var b = until.coerceAtMost(e.length); while (b < e.length && e[b] != '\n') b++
        // A ``` that came or went changes what follows, up to the next one.
        val line = e.subSequence(a, b)
        var inCode = l.inFence(e, a)
        if (fenced || line.contains("```")) { val stop = minOf(e.length, b + 20_000); var n = b; while (n < stop && !(e[n] == '`' && n + 2 < e.length && e[n + 1] == '`' && e[n + 2] == '`')) n++; b = n; while (b < e.length && e[b] != '\n') b++ }
        val want = l.style(e.subSequence(a, b).toString(), all = true, fence = inCode).spanStyles.filter { it.end > it.start }
        val have = e.getSpans(a, b, Look::class.java).filter { e.getSpanEnd(it) > a || e.getSpanStart(it) == e.getSpanEnd(it) }
        val same = have.size == want.size && have.map { Triple(e.getSpanStart(it) - a, e.getSpanEnd(it) - a, it.style) }.toSet() == want.map { Triple(it.start, it.end, it.item) }.toSet()
        if (same) return
        have.forEach { e.removeSpan(it) }
        want.forEach { e.setSpan(Look(it.item, base), a + it.start, a + it.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    /** Shows [v], changing only the part of the text that is different. */
    fun put(v: TextFieldValue) {
        if (v === known || !ready) return
        val old = known.text; val new = v.text
        mine = true
        if (new !== old && new != old) {
            val e = text.editableText
            var a = 0; val n = minOf(old.length, new.length); while (a < n && old[a] == new[a]) a++
            var z = 0; while (z < n - a && old[old.length - 1 - z] == new[new.length - 1 - z]) z++
            e.replace(a, old.length - z, new, a, new.length - z)
        }
        val s = v.selection.start.coerceIn(0, text.length()); val t = v.selection.end.coerceIn(0, text.length())
        if (text.selectionStart != s || text.selectionEnd != t) { text.setSelection(s, t); post { showCursor() } }
        mine = false
        known = v
    }

    /** Brings the line with the cursor into view, a bit away from the edge. */
    fun showCursor() {
        val l = text.layout ?: return
        if (!text.isFocused || hold >= 0) return
        val i = l.getLineForOffset(text.selectionEnd.coerceAtLeast(0)); val m = minOf(text.step * 2, height / 4f)
        val top = text.top + l.getLineTop(i); val bottom = text.top + l.getLineBottom(i)
        if (bottom + m > scrollY + height) smoothScrollTo(0, (bottom + m - height).toInt()) else if (top - m / 2 < scrollY) smoothScrollTo(0, (top - m / 2).toInt().coerceAtLeast(0))
    }
    private fun tellSize() { state.high = height; state.max = (column.height - height).coerceAtLeast(0); state.at = scrollY }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); if (hold >= 0 && scrollY != hold) scrollTo(0, hold); tellSize() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (h < oh) post { showCursor() } }
    override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); state.at = t; if (hold >= 0 && t != hold) post { if (hold >= 0) scrollTo(0, hold) } }
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { if (ev.actionMasked == MotionEvent.ACTION_DOWN) hold = -1; return super.dispatchTouchEvent(ev) }
}

/** What the page looks like. Equal means nothing has to be set again. */
data class LongLook(val ink: Int, val accent: Int, val ruled: Int, val sizeSp: Float, val sizePx: Float, val spacing: Float, val face: Typeface, val linePercent: Int, val caps: Boolean, val correct: Boolean, val side: Int)

/**
 * [value] with [above] before it and [below] after it on one page. [onEdit] is told about each change and answers with what the note should
 * be then (a list that carries on, a pasted table).
 */
@Composable
fun LongEditor(state: LongEditorState, value: TextFieldValue, start: Int, live: LiveMarkdown?, look: LongLook, onEdit: (TextFieldValue) -> TextFieldValue, onFocus: (Boolean) -> Unit, modifier: Modifier, above: @Composable () -> Unit, below: @Composable () -> Unit) {
    val edit by rememberUpdatedState(onEdit); val focus by rememberUpdatedState(onFocus)
    val context = rememberCompositionContext()
    var loaded by remember { mutableStateOf<Pair<CharSequence, TextFieldValue>?>(null) }
    val latest by rememberUpdatedState(value)
    LaunchedEffect(live) { val v = latest; loaded = withContext(Dispatchers.Default) { dressed(v.text, live, look.sizeSp) } to v }
    DisposableEffect(state) { onDispose { state.pane = null } }
    AndroidView(factory = { c ->
        Pane(c, state).also { p ->
            state.pane = p; p.hold = start
            p.above.setParentCompositionContext(context); p.below.setParentCompositionContext(context)
            p.above.setContent(above); p.below.setContent(below)
            p.edited = { edit(it) }
            p.text.setOnFocusChangeListener { _, f -> focus(f) }
        }
    }, modifier = modifier.clipToBounds(), update = { p ->
        if (p.tag != look) {
            p.tag = look; val t = p.text
            t.setTextColor(look.ink); t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, look.sizePx); t.typeface = look.face; t.letterSpacing = look.spacing
            val step = look.sizePx * look.linePercent / 100f
            t.step = step; t.ruled = look.ruled
            val natural = t.paint.fontMetrics.let { it.descent - it.ascent }; t.setLineSpacing(step - natural, 1f); t.includeFontPadding = false
            t.highlightColor = (look.accent and 0xFFFFFF) or 0x55000000
            if (android.os.Build.VERSION.SDK_INT >= 29) { t.textCursorDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(look.accent); setSize((2 * p.resources.displayMetrics.density).toInt(), 0) }; listOf(t.textSelectHandle, t.textSelectHandleLeft, t.textSelectHandleRight).forEach { it?.setTint(look.accent) } }
            val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or (if (look.caps) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0) or (if (look.correct) InputType.TYPE_TEXT_FLAG_AUTO_CORRECT else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            if (t.inputType != type) { t.inputType = type; t.typeface = look.face }
            p.setPadding(look.side, 0, look.side, 0)
        }
        loaded?.let { (text, v) ->
            if (p.text.getTag() !== text) {
                // First time, or other colours: the page as it was, with what has been typed since put in after it.
                val at = if (p.ready) p.scrollY else p.hold
                p.text.tag = text; p.ready = false; p.live = live; p.base = look.sizeSp
                p.text.setText(text, android.widget.TextView.BufferType.EDITABLE)
                p.mine = true; p.text.setSelection(v.selection.start.coerceIn(0, p.text.length()), v.selection.end.coerceIn(0, p.text.length())); p.mine = false
                p.known = v; p.ready = true; p.hold = at
            }
        }
        p.put(value)
    })
}
