package dev.wonderdesk.scribble

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.wonderdesk.shared.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where you were in each note: how far it was scrolled and where the cursor stood. Kept for the last few hundred notes. */
object Places {
    private fun prefs(c: Context) = c.getSharedPreferences("scribble-places", Context.MODE_PRIVATE)
    fun get(c: Context, id: String): Pair<Int, Int> = prefs(c).getString(id, null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size >= 2 }?.let { it[0] to it[1] } ?: (0 to 0)
    fun set(c: Context, id: String, scroll: Int, cursor: Int) {
        val p = prefs(c); val e = p.edit().putString(id, "$scroll,$cursor,${System.currentTimeMillis() / 1000}")
        if (p.all.size > 400) p.all.entries.sortedBy { (it.value as? String)?.substringAfterLast(',')?.toLongOrNull() ?: 0L }.take(100).forEach { e.remove(it.key) }
        e.apply()
    }
}

/** The notes open in tabs, remembered for each notes folder. */
class OpenTabs(private val c: Context) {
    data class Tab(val id: String, val title: String)
    val list = mutableStateListOf<Tab>()
    private var key = ""
    fun load(folder: String) {
        key = "tabs:$folder"; list.clear()
        runCatching { val a = JSONArray(c.prefs("scribble").getString(key, "[]")); for (i in 0 until a.length()) a.getJSONObject(i).let { list += Tab(it.getString("id"), it.getString("t")) } }
    }
    private fun save() { if (key.isNotEmpty()) c.prefs("scribble").edit().putString(key, JSONArray(list.map { JSONObject().put("id", it.id).put("t", it.title) }).toString()).apply() }
    /** Adds a note that was opened, or keeps its tab's title right. The oldest tab goes when there are too many to be of use. */
    fun show(id: String, title: String) {
        val i = list.indexOfFirst { it.id == id }
        if (i >= 0) { if (list[i].title != title) { list[i] = Tab(id, title); save() }; return }
        list += Tab(id, title); if (list.size > 12) list.removeAt(0); save()
    }
    /** Closes a tab; returns the one next to it. */
    fun close(id: String): Tab? {
        val i = list.indexOfFirst { it.id == id }; if (i < 0) return null
        list.removeAt(i); save()
        return list.getOrNull(i) ?: list.getOrNull(i - 1)
    }
    fun closeAll() { list.clear(); save() }
}

/** What was typed into a file on a computer, kept here until Ripple has taken it, so neither a crash nor a lost connection can lose it. */
object Drafts {
    private fun file(c: Context, uri: String) = File(File(c.filesDir, "drafts").apply { mkdirs() }, java.security.MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ".json")
    fun keep(c: Context, uri: String, base: String, text: String) { runCatching { val f = file(c, uri); val t = File(f.path + ".tmp"); t.writeText(JSONObject().put("base", base).put("text", text).toString()); t.renameTo(f) } }
    fun of(c: Context, uri: String): Pair<String, String>? = runCatching { JSONObject(file(c, uri).readText()).let { it.getString("base") to it.getString("text") } }.getOrNull()
    fun done(c: Context, uri: String) { file(c, uri).delete() }
}

/** Open notes along the top, with the folder panel's button first. Shown both over a note and over the list of notes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabStrip(tabs: OpenTabs, current: String?, showTabs: Boolean, onPanel: () -> Unit, onOpen: (OpenTabs.Tab) -> Unit, onClose: (OpenTabs.Tab) -> Unit, onNew: () -> Unit) {
    val p = wonderPalette()
    val state = rememberLazyListState()
    LaunchedEffect(current, tabs.list.size) { val i = tabs.list.indexOfFirst { it.id == current }; if (i >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == i && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) state.animateScrollToItem(i) }
    Row(Modifier.fillMaxWidth().background(p.panel.copy(alpha = .82f)).height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPanel, Modifier.size(46.dp, 42.dp)) { Icon(WonderIcons.FolderOpen, "Folders", Modifier.size(22.dp), tint = p.accent) }
        if (!showTabs || tabs.list.isEmpty()) { Text("Folders", Modifier.weight(1f).clickable(onClick = onPanel), color = p.secondaryText, style = MaterialTheme.typography.labelLarge); return@Row }
        LazyRow(Modifier.weight(1f), state = state, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items(tabs.list, key = { it.id }) { t ->
                val on = t.id == current; var menu by remember { mutableStateOf(false) }
                Row(Modifier.height(34.dp).widthIn(max = 170.dp).clip(RoundedCornerShape(10.dp)).background(if (on) p.accent.copy(alpha = .20f) else p.text.copy(alpha = .06f))
                    .border(1.dp, if (on) p.accent.copy(alpha = .6f) else Color.Transparent, RoundedCornerShape(10.dp)).combinedClickable(onClick = { onOpen(t) }, onLongClick = { menu = true }).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.title, Modifier.weight(1f, fill = false), color = if (on) p.text else p.secondaryText, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.size(30.dp, 34.dp).clickable { onClose(t) }, contentAlignment = Alignment.Center) { Icon(WonderIcons.Close, "Close ${t.title}", Modifier.size(14.dp), tint = p.secondaryText) }
                    DropdownMenu(menu, { menu = false }) { MenuBack { menu = false };
                        DropdownMenuItem({ Text("Close the others") }, { menu = false; tabs.list.toList().filter { it.id != t.id }.forEach(onClose) })
                        DropdownMenuItem({ Text("Close all") }, { menu = false; tabs.list.toList().forEach(onClose) })
                    }
                }
            }
        }
        IconButton(onClick = onNew, Modifier.size(44.dp, 42.dp)) { Icon(WonderIcons.Add, "New note", Modifier.size(20.dp), tint = p.accent) }
    }
}

/** One line of the tree that can be seen now. */
private data class Line(val key: String, val depth: Int, val name: String, val folder: String? = null, val note: Note? = null, val file: String? = null, val count: Int = 0)

/**
 * The folder tree, sliding in from the left over whatever is open, as in Obsidian. [others] are files in the folder that aren't notes.
 * It opens with the current note in view.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderPanel(open: Boolean, title: String, onComputer: Boolean, notes: List<Note>, folders: List<String>, others: List<String>, expanded: MutableList<String>, current: Note?, icon: (String) -> ImageVector, onDismiss: () -> Unit,
                onNote: (Note) -> Unit, onFile: (String) -> Unit, onNewNote: (String) -> Unit, onNewFolder: (String) -> Unit, onTrash: (Note) -> Unit, onVault: () -> Unit) = WonderKitTheme {
    val p = wonderPalette()
    if (open) BackHandler { onDismiss() }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
        }
        AnimatedVisibility(open, enter = slideInHorizontally(tween(200)) { -it }, exit = slideOutHorizontally(tween(160)) { -it }) {
            var query by remember { mutableStateOf("") }
            LaunchedEffect(Unit) { current?.folder?.takeIf { it.isNotBlank() }?.split('/')?.let { parts -> for (k in parts.indices) parts.take(k + 1).joinToString("/").let { if (it !in expanded) expanded.add(it) } } }
            val open0 = expanded.toList()
            val lines = remember(notes, folders, others, open0, query) { treeLines(notes, folders, others, open0.toSet(), query.trim()) }
            val state = rememberLazyListState()
            LaunchedEffect(Unit) { val i = lines.indexOfFirst { it.note?.id == current?.id && current != null }; if (i > 6) state.scrollToItem(i - 4) }
            var drag by remember { mutableFloatStateOf(0f) }
            Column(Modifier.fillMaxHeight().fillMaxWidth(.84f).widthIn(max = 380.dp).background(p.panel).pointerInput(Unit) { detectHorizontalDragGestures(onDragStart = { drag = 0f }) { _, d -> drag += d; if (drag < -120f) onDismiss() } }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onVault).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onComputer) ComputerGlyph(Modifier.size(20.dp), OnComputerColor) else Icon(WonderIcons.FolderOpen, null, Modifier.size(20.dp), tint = p.accent)
                    Text(title, Modifier.weight(1f).padding(horizontal = 10.dp), color = p.text, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { onNewNote(current?.folder.orEmpty()) }, Modifier.size(40.dp)) { Icon(WonderIcons.NoteAdd, "New note", Modifier.size(20.dp), tint = p.accent) }
                    IconButton(onClick = { onNewFolder("") }, Modifier.size(40.dp)) { Icon(WonderIcons.CreateNewFolder, "New folder", Modifier.size(20.dp), tint = p.accent) }
                    IconButton(onClick = { expanded.clear() }, Modifier.size(40.dp)) { Icon(WonderIcons.ExpandLess, "Close all folders", Modifier.size(20.dp), tint = p.accent) }
                }
                SearchField(query, { query = it }, "Find by name", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (lines.isEmpty()) Text(if (query.isBlank()) "Nothing in here yet" else "No file has “${query.trim()}” in its name", Modifier.padding(18.dp), color = p.secondaryText, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state, contentPadding = PaddingValues(8.dp, 4.dp, 8.dp, 24.dp)) {
                    items(lines, key = { it.key }) { l ->
                        val on = l.note != null && l.note.id == current?.id; val isOpen = l.folder != null && l.folder in expanded
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) p.accent.copy(alpha = .20f) else Color.Transparent).combinedClickable(onLongClick = { if (l.file == null) menu = true }, onClick = {
                                when { l.folder != null -> if (isOpen) expanded.removeAll { it == l.folder || it.startsWith(l.folder + "/") } else expanded.add(l.folder); l.note != null -> onNote(l.note); l.file != null -> onFile(l.file) }
                            }).heightIn(min = 38.dp).padding(start = (6 + l.depth * 16).dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (l.folder != null) Icon(if (isOpen) WonderIcons.ExpandMore else WonderIcons.ChevronRight, null, Modifier.size(18.dp), tint = p.secondaryText) else Spacer(Modifier.width(18.dp))
                                Icon(when { l.folder != null -> if (isOpen) WonderIcons.FolderOpen else WonderIcons.Folder; l.note?.sketch == true -> WonderIcons.Brush; l.note != null -> WonderIcons.Description; else -> icon(l.file!!) }, null, Modifier.padding(horizontal = 6.dp).size(18.dp),
                                    tint = when { l.folder != null -> Color(0xFF4A90E2); l.note?.pinned == true -> Color(0xFFE39A12); on -> p.accent; else -> p.secondaryText })
                                Text(l.name, Modifier.weight(1f), color = if (l.file != null) p.secondaryText else p.text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (on || l.folder != null) FontWeight.Medium else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (l.folder != null && l.count > 0) Text("${l.count}", color = p.secondaryText, style = MaterialTheme.typography.labelSmall)
                            }
                            DropdownMenu(menu, { menu = false }) { MenuBack { menu = false };
                                if (l.folder != null) {
                                    DropdownMenuItem({ Text("New note here") }, { menu = false; onNewNote(l.folder) }, leadingIcon = { Icon(WonderIcons.NoteAdd, null) })
                                    DropdownMenuItem({ Text("New folder inside") }, { menu = false; onNewFolder(l.folder) }, leadingIcon = { Icon(WonderIcons.CreateNewFolder, null) })
                                } else if (l.note != null) DropdownMenuItem({ Text("Move to trash", color = p.danger) }, { menu = false; onTrash(l.note) }, leadingIcon = { Icon(WonderIcons.Delete, null, tint = p.danger) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The rows of the tree: folders first, then notes and files, each level by name. A search shows every match with the folders that lead to it. */
private fun treeLines(notes: List<Note>, folders: List<String>, others: List<String>, open: Set<String>, query: String): List<Line> {
    val find = query.isNotEmpty()
    val live = notes.filter { it.trashed == 0L && (!find || it.displayTitle.contains(query, true)) }
    val files = others.filter { !find || it.substringAfterLast('/').contains(query, true) }
    fun up(f: String) = f.split('/').let { s -> s.indices.map { s.take(it + 1).joinToString("/") } }
    val dirs = (live.map { it.folder } + files.map { it.substringBeforeLast('/', "") } + if (find) folders.filter { it.substringAfterLast('/').contains(query, true) } else folders).filter { it.isNotBlank() }.distinct().flatMap(::up).distinct()
    val kids = dirs.groupBy { it.substringBeforeLast('/', "") }; val inDir = live.groupBy { it.folder }; val filesIn = files.groupBy { it.substringBeforeLast('/', "") }
    val counts = HashMap<String, Int>()
    (live.map { it.folder } + files.map { it.substringBeforeLast('/', "") }).filter { it.isNotBlank() }.forEach { f -> up(f).forEach { counts.merge(it, 1, Int::plus) } }
    val out = ArrayList<Line>()
    fun walk(dir: String, depth: Int) {
        kids[dir].orEmpty().sortedBy { it.lowercase() }.forEach { d -> out += Line("f:$d", depth, d.substringAfterLast('/'), folder = d, count = counts[d] ?: 0); if (find || d in open) walk(d, depth + 1) }
        inDir[dir].orEmpty().sortedBy { it.displayTitle.lowercase() }.forEach { out += Line("n:${it.id}", depth, it.displayTitle, note = it) }
        filesIn[dir].orEmpty().sortedBy { it.lowercase() }.forEach { out += Line("o:$it", depth, it.substringAfterLast('/'), file = it) }
    }
    walk("", 0)
    return out
}
