package dev.wonderdesk.scribble

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.wonderdesk.shared.*
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** A heading of a note and where it starts. */
data class Head(val text: String, val level: Int, val at: Int)

private val RX_MARKS = Regex("[*_`~=]{1,3}|\\[\\[|\\]\\]")

fun headsOf(text: String): List<Head> {
    val out = ArrayList<Head>(); var at = 0; var fence = false
    while (at < text.length) {
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        if (text.startsWith("```", at)) fence = !fence
        else if (!fence && text[at] == '#') {
            var n = at; while (n < end && text[n] == '#') n++
            val level = n - at
            if (level <= 6 && n < end && text[n] == ' ') { val t = text.substring(n + 1, end).replace(RX_MARKS, "").trim(); if (t.isNotEmpty()) out += Head(t, level, at) }
        }
        at = end + 1
    }
    return out
}

/** Which labels fit next to the bar: the big headings first, none closer than [gap] to another. [y] is where each belongs. */
fun fitting(heads: List<Head>, y: List<Float>, gap: Float): List<Int> {
    val kept = ArrayList<Int>()
    for (i in heads.indices.sortedWith(compareBy({ heads[it].level }, { it }))) if (kept.none { abs(y[it] - y[i]) < gap }) kept += i
    return kept.sorted()
}

/**
 * The bar at the side of a long note. Drag the handle to move through the note; while you do, its headings stand next to it at their
 * places. A tap on the handle lists them all. [position] and the result of [where] go from 0 (top) to 1 (end).
 */
@Composable
fun SideScroller(position: () -> Float, page: () -> Float, moving: () -> Boolean, heads: List<Head>, where: (Head) -> Float, onTo: (Float) -> Unit, modifier: Modifier = Modifier) {
    val p = wonderPalette(); val view = LocalView.current; val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf(false) }
    var awake by remember { mutableStateOf(true) }
    val busy = moving() || dragging
    LaunchedEffect(busy) { if (busy) awake = true else { delay(1400); awake = false } }
    val shown by animateFloatAsState(if (awake) 1f else .45f, label = "bar")
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val handle = with(density) { 52.dp.toPx() }; val high = constraints.maxHeight.toFloat(); val room = (high - handle).coerceAtLeast(1f)
        if (page() <= 0f || page() > .67f) return@BoxWithConstraints   // no point in a note of a page and a half
        val places = if (dragging) heads.map { where(it).coerceIn(0f, 1f) } else emptyList()
        if (dragging && heads.isNotEmpty()) {
            val y = places.map { it * room + handle / 2 }
            val now = places.indexOfLast { it <= position() + .002f }
            Box(Modifier.matchParentSize().background(p.window.copy(alpha = .55f)))
            fitting(heads, y, with(density) { 30.dp.toPx() }).let { l -> if (now < 0 || now in l) l else l.filter { abs(y[it] - y[now]) >= with(density) { 30.dp.toPx() } } + now }.forEach { i ->
                val here = i == now; val shape = RoundedCornerShape(14.dp)
                Text(heads[i].text, Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (y[i] - 14.dp.toPx()).roundToInt().coerceIn(0, (high - 28.dp.toPx()).toInt().coerceAtLeast(0))) }.padding(end = 46.dp).widthIn(max = 250.dp)
                    .shadow(if (here) 4.dp else 1.dp, shape).clip(shape).background(if (here) p.accent else p.panel).border(1.dp, if (here) p.accent else p.panelBorder, shape).padding(horizontal = 11.dp, vertical = 5.dp),
                    color = if (here) androidx.compose.ui.graphics.Color.White else p.text, style = MaterialTheme.typography.labelMedium, fontWeight = if (heads[i].level <= 2) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (position().coerceIn(0f, 1f) * room).roundToInt()) }.size(40.dp, 52.dp).systemGestureExclusion().alpha(shown)
            .semantics { contentDescription = "Scroll through the note. Tap for its headings" }
            .pointerInput(room) {
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume()
                    val from = position(); var moved = 0f; var last = -1
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) { c.consume(); break }
                        // The handle itself moves with the finger, so what counts is how far the finger is from where it took hold.
                        moved += c.position.y - down.position.y
                        if (!dragging && abs(moved) > viewConfiguration.touchSlop / 2) { dragging = true; view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                        if (dragging) {
                            val to = (position() + (c.position.y - down.position.y) / room).coerceIn(0f, 1f); onTo(to)
                            val n = heads.indexOfLast { where(it) <= to + .002f }
                            if (n != last) { if (last != -1) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); last = n }
                        }
                        c.consume()
                    }
                    if (!dragging && from == position()) list = true
                    dragging = false
                }
            }, contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
            Column(Modifier.size(if (dragging) 34.dp else 24.dp, 46.dp).shadow(3.dp, shape).clip(shape).background(if (dragging) p.accent else p.panel).border(1.dp, p.panelBorder, shape), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                val tint = if (dragging) androidx.compose.ui.graphics.Color.White else p.secondaryText
                Icon(WonderIcons.ExpandLess, null, Modifier.size(18.dp), tint = tint); Icon(WonderIcons.ExpandMore, null, Modifier.size(18.dp), tint = tint)
            }
        }
    }
    if (list) WonderDialog(onDismissRequest = { list = false }, title = { Text("Headings") }, text = {
        if (heads.isEmpty()) Text("This note has no headings yet. Start a line with # and a space to make one.", color = p.secondaryText)
        else LazyColumn(Modifier.heightIn(max = 420.dp)) {
            val now = heads.indexOfLast { where(it) <= position() + .002f }; val top = heads.minOf { it.level }
            items(heads.size) { i -> val h = heads[i]
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { list = false; onTo(where(h)) }.padding(start = (8 + (h.level - top) * 16).dp, end = 8.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (i == now) { Box(Modifier.size(7.dp).clip(CircleShape).background(p.accent)); Spacer(Modifier.width(8.dp)) }
                    Text(h.text, color = if (i == now) p.accent else p.text, fontWeight = if (h.level == top) FontWeight.SemiBold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { list = false }) { Text("Close") } })
}

/** Whether [value] has changed a moment ago. */
@Composable
fun rememberMoving(value: () -> Int): () -> Boolean {
    val moving = remember { mutableStateOf(false) }; val now = value()
    LaunchedEffect(now) { moving.value = true; delay(200); moving.value = false }
    return { moving.value }
}
