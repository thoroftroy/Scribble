@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.wonderdesk.scribble

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.wonderdesk.shared.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

class MainActivity : WonderActivity() {
    @Composable override fun Content() = ScribbleApp()
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); pendingIntent.value = intent }
    companion object { val pendingIntent = mutableStateOf<Intent?>(null) }
}

/** What Android must allow for this app to work fully; shown as a banner when off and in Settings. */
private val APP_NEEDS by lazy { listOf(
    WonderNeed("All files access", "Finds and edits text and Markdown files anywhere on your phone", required = false, access = SpecialAccess.Kind.ALL_FILES),
    WonderNeed.notifications("Note reminders", required = false),
) }

private const val ABOUT = "Scribble keeps your notes, lists and sketches on this phone. Organise them in folders, pin the important ones, " +
    "search everything, and import or export plain text and Markdown files. Deleted notes stay in the Trash for 30 days."

@Composable
fun ScribbleApp() {
    val context = LocalContext.current
    val store = remember { NoteStore(context) }
    val notes = remember { mutableStateListOf<Note>() }
    var folders by remember { mutableStateOf(store.folders()) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf("all") } // all | pinned | trash | folder:<name>
    var query by rememberSaveable { mutableStateOf("") }
    var sortRecent by rememberSaveable { mutableStateOf(context.prefs("scribble").getBoolean("sortRecent", true)) }
    var templates by remember { mutableStateOf(false) }
    var listMode by rememberSaveable { mutableStateOf(context.prefs("scribble").getBoolean("viewList", false)) }
    // The folder tree is a panel that slides in over a note or the list; open notes are tabs.
    var panel by rememberSaveable { mutableStateOf(false) }
    val tabs = remember { OpenTabs(context) }
    var useTabs by remember { mutableStateOf(context.prefs("scribble").getBoolean("tabs", true)) }
    // Kept here, not in the list itself, so coming back from a note finds the list where it was.
    val homeList = rememberTabTopList()
    val homeGrid = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
    var listedFor by rememberSaveable { mutableStateOf("all|") }
    LaunchedEffect(filter, query) { val k = "$filter|$query"; if (k != listedFor) { listedFor = k; homeList.scrollToItem(0); homeGrid.scrollToItem(0) } }
    val expanded = remember { mutableStateListOf<String>() }
    val treeSeeded = remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    val externals = remember { mutableStateListOf<Note>() }
    var others by remember { mutableStateOf<List<String>>(emptyList()) }
    // Saves run one at a time, in order. A note being saved is not replaced by what a refresh read from its file just before.
    val saver = remember { Dispatchers.IO.limitedParallelism(1) }
    val edits = remember { HashMap<String, Int>() }
    val pending = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    // Notes that couldn't be saved, and why. They are tried again until it works, and the note says so.
    val unsaved = remember { androidx.compose.runtime.mutableStateMapOf<String, Pair<Note, String>>() }
    fun save(n: Note, block: () -> Unit) {
        val mine = (edits[n.id] ?: 0) + 1
        edits[n.id] = mine; pending[n.id] = (pending[n.id] ?: 0) + 1
        scope.launch { try { withContext(saver) { runCatching(block) }
            .onSuccess { if (edits[n.id] == mine) unsaved.remove(n.id) }
            .onFailure { if (edits[n.id] == mine) unsaved[n.id] = n to (it.message?.takeIf { m -> m.isNotBlank() } ?: "It couldn't be saved") }
        } finally { pending[n.id] = (pending[n.id] ?: 1) - 1 } }
    }
    val refreshes = remember { kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED) }
    val sends = remember { kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED) }
    val computerFolders by rememberComputerFolders { refreshes.trySend(Unit) }
    val synced = computerFolders.folders.firstOrNull { it.local == store.root?.path }
    val onScreen = rememberIsResumed()
    // Notes shared through Ripple one by one (not a whole folder): sent after each pause in typing, also under a new name.
    val noteSends = remember { kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.CONFLATED) }
    var noteState by remember { mutableStateOf<ComputerFolders.NoteState?>(null) }
    val openFile = openId?.let { id -> externals.find { it.id == id }?.external }
    // The same for a file that is only on the computer: is what was written there yet, and did it change there?
    var linkState by remember { mutableStateOf<Pair<String, String>?>(null) }
    val changedThere = remember { mutableSetOf<String>() }
    LaunchedEffect(openFile, onScreen) {
        if (openFile == null || !Documents.isLink(openFile)) { linkState = null; return@LaunchedEffect }
        if (!onScreen) return@LaunchedEffect
        var version: String? = null; var k = 0
        while (true) {
            linkState = withContext(Dispatchers.IO) { runCatching { ComputerFolders.call(context, "file_status", "uri" to openFile).let { b -> b.getString("state")?.let { it to b.getString("text").orEmpty() } } }.getOrNull() }
            val st = linkState?.first
            if (st == "waiting") { if (k % 4 == 0) withContext(Dispatchers.IO) { runCatching { ComputerFolders.call(context, "file_send", "uri" to openFile) } } }
            else if (k % 3 == 0) withContext(Dispatchers.IO) { Documents.linkVersion(context, openFile) }?.let { v -> if (version != null && v != version) { changedThere += openFile; refreshes.trySend(Unit) }; version = v }
            k++; delay(if (st == "sending" || (pending["ext:$openFile"] ?: 0) > 0) 500 else 1500)
        }
    }
    LaunchedEffect(Unit) {
        val moves = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String>>()
        fun tellMoves() { while (true) { val m = moves.peek() ?: return; ComputerFolders.call(context, "note_moved", "path" to m.first, "to" to m.second); moves.remove(m) } }
        if (ComputerFolders.installed(context)) Documents.onMoved = { a, b -> moves.add(a to b); runCatching { tellMoves() } }
        for (opened in noteSends) {
            while (System.currentTimeMillis() - Documents.renamedAt < 2500) delay(300)
            withContext(Dispatchers.IO) { runCatching { tellMoves() }; runCatching { ComputerFolders.call(context, "note_sync", "path" to Documents.where(opened)) } }
        }
    }
    // How the open note is doing, kept up to date while it is on screen.
    LaunchedEffect(openFile, onScreen) {
        if (openFile == null) { noteState = null; return@LaunchedEffect }
        if (!onScreen || !ComputerFolders.installed(context)) return@LaunchedEffect
        var first = true
        while (true) {
            noteState = if (Documents.isLink(openFile)) null else withContext(Dispatchers.IO) { ComputerFolders.note(context, Documents.where(openFile)) }
            if (noteState == null && !first) break   // an ordinary file
            if (first && noteState != null) noteSends.trySend(openFile)
            first = false
            delay(3000)
        }
    }
    LaunchedEffect(Unit) { store.onWrite = { if (ComputerFolders.isSynced(store.root?.path)) sends.trySend(Unit) } }
    // Something was written here: Ripple sends it to the computer straight away. Away from the computer it goes out later.
    LaunchedEffect(Unit) { for (x in sends) { val dir = store.root?.path ?: continue
        // While a name is being typed the file is renamed at every pause: wait for the name to settle instead of sending each one.
        while (System.currentTimeMillis() - store.renamedAt < 2500) delay(300)
        withContext(Dispatchers.IO) { runCatching { ComputerFolders.sync(context, dir) } }; refreshes.trySend(Unit) } }
    LaunchedEffect(onScreen, loaded) { if (onScreen && loaded && ComputerFolders.isSynced(store.root?.path)) { refreshes.trySend(Unit); sends.trySend(Unit) } }
    // Files changed on the computer: show them, including in the note that is open.
    LaunchedEffect(Unit) { for (x in refreshes) {
        if (!loaded) continue
        val before = HashMap(edits); val from = store.fs
        fun settled(id: String) = (pending[id] ?: 0) == 0 && edits[id] == before[id]
        val quiet = pending.filterValues { it > 0 }.keys.toSet()
        val (fresh, dirs) = withContext(Dispatchers.IO) { runCatching { store.all() to store.folders() }.getOrNull() } ?: continue
        if (!loaded || store.fs !== from) continue
        val byId = fresh.associateBy { it.id }
        val now = notes.map { it.id }.toSet()
        for (i in notes.indices.reversed()) { val n = notes[i]; if (n.id in quiet || !settled(n.id)) continue
            // A note you haven't named is called after its first words on disk; its title stays empty here so it can keep following them.
            val f = byId[n.id]?.let { if (n.title.isBlank() && n.trashed == 0L) it.copy(title = "") else it }
            if (f == null) notes.removeAt(i) else if (f != n) { notes[i] = f; withContext(Dispatchers.IO) { store.shown(f) } } }
        fresh.filter { it.id !in now && settled(it.id) }.forEach { f -> notes.add(f); withContext(Dispatchers.IO) { store.shown(f) } }
        folders = dirs; others = store.otherFiles
        for (i in externals.indices) { val e = externals[i]; if (e.id in quiet || !settled(e.id)) continue
            val f = withContext(Dispatchers.IO) { if (Documents.isLink(e.external)) return@withContext if (changedThere.remove(e.external)) Documents.read(e.external)?.let { t -> e.copy(body = t) } else null; val at = Documents.where(e.external); if (File(at).lastModified() != e.updated) Documents.read(at)?.let { t -> e.copy(body = t, updated = File(at).lastModified()) } else null } ?: continue
            if (settled(e.id) && f.body != e.body && i < externals.size && externals[i].id == e.id) { Documents.shown(Documents.where(e.external), f.body); externals[i] = f } }
    } }
    fun upsert(n: Note) {
        if (n.external.isNotEmpty()) {
            // A document from elsewhere on the phone: save straight back to its own file.
            val i = externals.indexOfFirst { it.id == n.id }
            if (i >= 0) externals[i] = n else externals.add(n)
            save(n) {
                val text = Documents.save(n)
                val at = Documents.where(n.external)
                if (store.root?.let { at.startsWith(it.path + "/") } == true) store.onWrite()
                // A file in some other folder Ripple keeps in step (opened from Wayfinder, say) has to go out as well.
                else if (ComputerFolders.isSynced(at)) scope.launch(Dispatchers.IO) { runCatching { ComputerFolders.sync(context, File(at).parent ?: at) } }
                if (noteState != null) noteSends.trySend(n.external)
                // It was changed on the computer too, and both were put together: show that, unless more was typed meanwhile.
                if (text != n.body) scope.launch { val k = externals.indexOfFirst { it.id == n.id }; if (k >= 0 && externals[k].body == n.body) { Documents.shown(at, text); externals[k] = externals[k].copy(body = text) } }
            }
            return
        }
        val i = notes.indexOfFirst { it.id == n.id }
        if (i >= 0) notes[i] = n else notes.add(0, n)
        save(n) { store.save(n); NotepadWidget.refresh(context) }
    }
    LaunchedEffect(unsaved.isNotEmpty()) { while (unsaved.isNotEmpty()) { delay(4000); unsaved.values.toList().forEach { (n, _) -> if ((pending[n.id] ?: 0) == 0) upsert(n) } } }
    fun newNote(body: String = "", title: String = "", sketch: Boolean = false): Note {
        val np = context.prefs("scribble")
        val blank = title.isBlank() && body.isBlank() && !sketch
        val t0 = if (blank && np.getBoolean("autoTitle", false)) java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")) else title
        val b0 = if (blank) np.getString("starter", "").orEmpty() else body
        val n = Note(title = t0, body = b0, sketch = sketch, folder = filter.removePrefix("folder:").takeIf { filter.startsWith("folder:") } ?: "")
        upsert(n); openId = n.id; return n
    }
    LaunchedEffect(Unit) {
        val all = withContext(Dispatchers.IO) { store.all() }
        withContext(Dispatchers.IO) { all.forEach { store.shown(it) } }
        notes.addAll(all); others = store.otherFiles
        // Bring over the single draft from older versions of Scribble.
        val old = context.getSharedPreferences("draft", Context.MODE_PRIVATE)
        val draft = old.getString("text", null)
        if (!draft.isNullOrBlank() && all.isEmpty()) {
            upsert(Note(title = old.getString("name", "")?.removeSuffix(".txt").orEmpty().takeIf { it != "Note" } ?: "", body = draft))
            old.edit().clear().apply()
        }
        tabs.load(store.root?.path.orEmpty())
        loaded = true
    }
    val toast = remember { mutableStateOf<(String) -> Unit>({}) }
    val openVault = remember { mutableStateOf<(File) -> Unit>({}) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var updating by remember { mutableStateOf<ComputerFolder?>(null) }
    LaunchedEffect(synced?.ok) { if (synced?.ok == true) updating = null }   // updated some other way meanwhile
    // Shared text and opened files become new notes.
    val incoming by MainActivity.pendingIntent
    LaunchedEffect(loaded, incoming) {
        if (!loaded) return@LaunchedEffect
        // Take the request once: onNewIntent also stores it as the activity's intent, which used to be handled a second time.
        val act = context as ComponentActivity
        val intent = incoming ?: act.intent
        act.intent = Intent()
        MainActivity.pendingIntent.value = null
        // Not in this effect: taking the request changes [incoming], which restarts the effect and would stop a file that is still
        // being read from a computer, so Scribble came to the front and then never opened it.
        scope.launch {
        if (intent?.data != null || intent?.hasExtra("path") == true) { picking = false; updating = null }
        intent?.getStringExtra("open")?.let { id -> if (notes.any { it.id == id }) openId = id }
        if (intent?.getBooleanExtra("new", false) == true) newNote()
        // Ripple opened a computer's folder.
        intent?.getStringExtra("vault")?.let { v -> openId = null; openVault.value(File(v)) }
        // Another Wonderdesk app (Ripple's notepads) asks to edit a file in place.
        intent?.getStringExtra("path")?.let { p ->
            val doc = if (Documents.canEditAll()) Documents.open(p) else null
            if (doc != null) { externals.removeAll { it.id == doc.id }; externals.add(doc); openId = doc.id }
            else toast.value("Allow all files access in Scribble's settings to edit shared notepads")
        }
        when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { newNote(it.take(1_000_000), intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()) }
            Intent.ACTION_VIEW -> intent.data?.let { uri ->
                // With all-files access, edit the real file in place; otherwise bring a copy in as a note.
                val doc = if (Documents.canEditAll()) Documents.uriToPath(context, uri)?.let { Documents.open(it) } else null
                if (doc != null) { externals.removeAll { it.id == doc.id }; externals.add(doc); openId = doc.id }
                // Read off the main thread: a file from a computer (Ripple) streams over the network as it is read.
                else {
                    // A file on a computer can take a few seconds (Ripple connects first): say so instead of looking stuck.
                    val slow = scope.launch { delay(1000); android.widget.Toast.makeText(context, "Opening the file from your computer…", android.widget.Toast.LENGTH_SHORT).show() }
                    val onComputer = isOnComputer(uri)
                    // A file on the computer is edited there, not copied: no new note, and opening it again opens the same one.
                    val r = withContext(Dispatchers.IO) { runCatching { if (onComputer) Documents.openLink(context, uri) to "" else readText(context, uri).let { (t, n) -> Note(body = t, title = n) to n } } }
                    slow.cancel()
                    // The notes may have been reloading meanwhile (another folder opened): wait, or the new note would be cleared away.
                    snapshotFlow { loaded }.first { it }
                    r.onSuccess { (note, name) ->
                        if (onComputer) { externals.removeAll { it.id == note.id }; externals.add(note); openId = note.id }
                        else newNote(note.body, name)
                    }.onFailure {
                        val msg = "Couldn't open that file: " + (it.message ?: it.javaClass.simpleName)
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { readText(context, uri) } }
                .onSuccess { (t, name) -> newNote(t, name); toast.value("Imported $name") }
                .onFailure { toast.value(it.message ?: "Couldn't read that file") }
        }
    }
    /** Reads a file that isn't one of this folder's notes and shows it: on this phone, or on a computer. */
    fun openOutside(where: String) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { if (Documents.isLink(where)) Documents.openLink(context, android.net.Uri.parse(where)) else Documents.open(where) ?: error("It isn't there any more") } }
            .onSuccess { doc -> externals.removeAll { it.id == doc.id }; externals.add(doc); openId = doc.id }
            .onFailure { openId = null; toast.value("Couldn't open that file: " + (it.message ?: "it can't be reached")) }
    }
    fun openTab(t: OpenTabs.Tab) {
        val n = notes.firstOrNull { it.id == t.id && it.trashed == 0L } ?: externals.firstOrNull { it.id == t.id } ?: notes.firstOrNull { it.trashed == 0L && it.displayTitle == t.title }
        when { n != null -> { if (n.id != t.id) tabs.close(t.id); openId = n.id }; t.id.startsWith("ext:") -> openOutside(t.id.removePrefix("ext:")); else -> { tabs.close(t.id); toast.value("“${t.title}” isn't here any more") } }
    }
    fun dropIfEmpty(id: String) { notes.find { it.id == id }?.let { n -> if (!n.sketch && n.title.isBlank() && n.body.isBlank()) { tabs.close(id); notes.remove(n); scope.launch(Dispatchers.IO) { store.deleteForever(n) } } } }
    fun closeTab(t: OpenTabs.Tab) { val next = tabs.close(t.id); if (openId == t.id) { if (next != null) openTab(next) else openId = null }; dropIfEmpty(t.id) }
    // A file that was open when Android closed Scribble comes back too.
    LaunchedEffect(loaded) { val id = openId; if (loaded && id != null && id.startsWith("ext:") && externals.none { it.id == id }) openOutside(id.removePrefix("ext:")) }
    val linkTrail = remember { mutableStateListOf<String>() }
    LaunchedEffect(openId) { if (openId == null) linkTrail.clear() }
    fun reloadFrom(tree: android.net.Uri?, vault: Vault? = null, wholePhone: Boolean = false) {
        loaded = false; expanded.clear(); treeSeeded.value = false; query = ""
        scope.launch {
            val list = withContext(saver) { if (wholePhone) store.useWholePhone() else if (vault != null) store.useVault(vault) else store.useFolder(tree); (store.all() to store.folders()).also { it.first.forEach { n -> store.shown(n) } } }
            notes.clear(); notes.addAll(list.first); folders = list.second; others = store.otherFiles; filter = "all"; tabs.load(store.root?.path.orEmpty()); loaded = true
            NotepadWidget.refresh(context)
        }
    }
    var needAccess by remember { mutableStateOf<File?>(null) }
    openVault.value = { f ->
        updating = null; picking = false
        if (!Documents.canEditAll()) needAccess = f
        else reloadFrom(null, vault = Vault(f.name, "", f.path))
    }
    needAccess?.let { f -> AccessGuide(SpecialAccess.Kind.ALL_FILES, "Scribble needs it to open ${f.name}, the folder from your computer.", onDismiss = { needAccess = null }, onGranted = { needAccess = null; openVault.value(f) }) }
    if (picking) { ComputerFolderPicker(onBack = { picking = false }) { f -> picking = false; openVault.value(f) }; return }
    val open = openId?.let { id -> notes.find { it.id == id } ?: externals.find { it.id == id } }
    LaunchedEffect(open?.id, open?.displayTitle, loaded) { if (loaded && open != null && open.trashed == 0L) tabs.show(open.id, open.displayTitle) }
    val strip: @Composable () -> Unit = { TabStrip(tabs, open?.id, useTabs, onPanel = { panel = true }, onOpen = ::openTab, onClose = ::closeTab, onNew = { newNote() }) }
    var newFolder by remember { mutableStateOf(false) }
    var subFolderOf by remember { mutableStateOf<String?>(null) }
    var vaultSheet by remember { mutableStateOf(false) }
    if (!treeSeeded.value && loaded && folders.isNotEmpty()) { treeSeeded.value = true; if (folders.size <= 30) expanded.addAll(folders.flatMap { f -> f.split('/').let { s -> s.indices.map { s.take(it + 1).joinToString("/") } } }.distinct()) }
    val drawer: @Composable () -> Unit = {
        val live = remember(notes.toList()) { notes.toList() }
        FolderPanel(panel, store.fs.label, synced != null, live, folders, others, expanded, open, ::otherIcon, onDismiss = { panel = false },
            onNote = { panel = false; openId = it.id },
            onFile = { f -> panel = false
                val file = File(store.root, f)
                if (file.extension.lowercase().let { it in Documents.EXT || it in Documents.CODE }) openOutside(file.path)
                else runCatching {
                    val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.files", file), type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure { toast.value("No app here can open ${file.name}") } },
            onNewNote = { f -> panel = false; val n = Note(folder = f); upsert(n); openId = n.id }, onNewFolder = { f -> if (f.isEmpty()) newFolder = true else subFolderOf = f },
            onTrash = { n -> upsert((notes.find { it.id == n.id } ?: n).copy(trashed = System.currentTimeMillis())); val next = tabs.close(n.id); if (openId == n.id) { openId = null; next?.let(::openTab) } },
            onVault = { panel = false; openId = null; vaultSheet = true })
        if (newFolder) InputDialog("New folder", "Folder name", confirm = "Create", onDismiss = { newFolder = false }) { name ->
            folders = (folders + name).distinct(); store.saveFolders(folders); if (panel) expanded.add(name) else filter = "folder:$name"
        }
        subFolderOf?.let { parent -> InputDialog("New folder in ${parent.substringAfterLast('/')}", "Folder name", confirm = "Create", onDismiss = { subFolderOf = null }) { name ->
            val full = "$parent/${name.trim('/')}"; folders = (folders + full).distinct(); store.saveFolders(folders); expanded.add(parent); expanded.add(full); subFolderOf = null
        } }
    }
    if (open != null) {
        if (open.sketch) SketchEditor(open, store, onChangeLocal = { n -> val i = notes.indexOfFirst { it.id == n.id }; if (i >= 0) notes[i] = n }, onClose = { openId = null }, onDelete = { upsert(open.copy(trashed = System.currentTimeMillis())); openId = null })
        else {
            // Where this file lives and whether the last words are there: always on screen, for every way a note can be on a computer.
            val at = if (open.external.isEmpty()) store.root?.path.orEmpty() + "/" else Documents.where(open.external)
            val home = computerFolders.folders.firstOrNull { at.startsWith(it.local + "/") }
            val failed = unsaved[open.id]?.second; val busy = (pending[open.id] ?: 0) > 0
            val status: Pair<String, Boolean>? = when {
                failed != null -> "Not saved yet, trying again: $failed" to true
                Documents.isLink(open.external) -> linkState?.let { (st, text) -> (if (busy && st != "waiting") "Saving to your computer" else text) to (st == "waiting") } ?: ((if (busy) "Saving to your computer" else "On your computer") to false)
                noteState != null -> noteState!!.text to noteState!!.waiting
                home != null -> (if (home.ok) "In sync with ${home.computer}" else home.status) to (!home.ok && !home.busy)
                ComputerFolders.isSynced(at) -> "From a folder on your computer" to false
                else -> null
            }
            // Every note has its own editor: switching tabs saves the one you leave and opens the other where you left it.
            androidx.compose.runtime.key(open.id) { NoteEditor(open, status != null, folders, notes, onOpenLink = { t ->
                // Following a link remembers where you came from, so Back returns to that note (like Obsidian).
                linkTrail.add(open.id)
                val target = notes.firstOrNull { it.trashed == 0L && it.displayTitle.equals(t, true) }
                if (target != null) openId = target.id else newNote(title = t)
            }, onChange = ::upsert, onClose = {
                dropIfEmpty(open.id)
                openId = linkTrail.removeLastOrNull()?.takeIf { id -> notes.any { it.id == id } || externals.any { it.id == id } }
            }, onDelete = {
                if (open.external.isNotEmpty()) toast.value(if (Documents.isLink(open.external)) "This file lives on your computer. Delete it in Wayfinder or Ripple." else "This file lives in ${java.io.File(open.external).parentFile?.name}. Delete it in Wayfinder.")
                else { upsert((notes.find { it.id == open.id } ?: open).copy(trashed = System.currentTimeMillis())); tabs.close(open.id); openId = null }
            }, onClash = { n, text -> scope.launch(saver) { store.keepOther(n, text) } }, onSynced = status?.first, syncWaiting = status?.second == true, saving = busy, failed = failed != null, strip = strip,
                onNewFolder = { f -> folders = (folders + f).distinct(); store.saveFolders(folders) }) }
        }
        drawer()
        return
    }
    var allFilesGuide by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf<ComputerFolder?>(null) }
    stopping?.let { f -> ConfirmDialog("Stop syncing “${f.name}”?", "The files stay on this phone and on ${f.computer}. They just stop updating each other.", "Stop syncing", {
        scope.launch(Dispatchers.IO) { runCatching { ComputerFolders.call(context, "folder_stop", "id" to f.id) } } }, { stopping = null }) }
    updating?.let { f -> WonderApp(appName = "Scribble", about = ABOUT, title = f.name, onBack = { updating = null }) { UpdateComputer(f.fp, f.computer) { updating = null; sends.trySend(Unit) } }; return }
    var wholePhoneAsk by remember { mutableStateOf(false) }
    if (allFilesGuide) AccessGuide(SpecialAccess.Kind.ALL_FILES, "Scribble uses it to find text and Markdown documents anywhere on your phone and to save edits back into them. Nothing leaves your phone.",
        onDismiss = { allFilesGuide = false }, onGranted = { filter = "device" })
    var confirmEmpty by remember { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t ->
        if (t != null) { runCatching { context.contentResolver.takePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }; reloadFrom(t) }
    }
    if (vaultSheet) WonderDialog(onDismissRequest = { vaultSheet = false }, title = { Text("Open a folder as a vault") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ComputerFolders.installed(context)) Panel(title = "On your computer", footer = if (computerFolders.folders.isEmpty()) "Pick a folder there and edit it here. Both sides stay the same." else "Hold a folder to stop syncing it.") {
                computerFolders.folders.forEach { f ->
                    ListRow(f.name, subtitle = f.remote + "\n" + f.status, icon = WonderIcons.Folder, tint = OnComputerColor, selected = f.id == synced?.id,
                        onLongClick = { vaultSheet = false; stopping = f }, onClick = { vaultSheet = false; openVault.value(File(f.local)) }); PanelDivider()
                }
                ListRow("Open a folder from your computer…", icon = WonderIcons.Add, tint = OnComputerColor, chevron = true, onClick = { vaultSheet = false; picking = true })
            }
            Text("On this phone", style = MaterialTheme.typography.labelMedium, color = wonderPalette().secondaryText)
            Panel {
                ListRow("Open a folder…", subtitle = "Pick any folder on this phone", icon = WonderIcons.FolderOpen, tint = Color(0xFF2E9E44), chevron = true, onClick = { vaultSheet = false; folderPicker.launch(null) }); PanelDivider()
                ListRow("Whole phone", subtitle = if (Documents.canEditAll()) "Every note and text file on this phone as one tree" else "Needs all files access", icon = WonderIcons.PhoneAndroid, tint = Color(0xFF16A085), chevron = true,
                    onClick = { vaultSheet = false; if (Documents.canEditAll()) reloadFrom(null, wholePhone = true) else wholePhoneAsk = true }, help = "Lets Scribble open any folder on the phone as a notes vault, like Obsidian."); PanelDivider()
                ListRow("Private to Scribble", subtitle = "Notes kept inside the app", icon = WonderIcons.Lock, tint = Color(0xFF7A7F87), onClick = { vaultSheet = false; reloadFrom(null) }, help = "Notes live in Scribble's own folder, which other apps can't see.")
            }
            // Obsidian vaults on this phone, found for you: one tap to open.
            // The search says what it is doing as it goes: which folder it is in, how many it has looked through, and each vault the moment it is found.
            var scanning by remember { mutableStateOf(true) }
            var checked by remember { mutableIntStateOf(0) }
            var scanFolder by remember { mutableStateOf("") }
            var liveFound by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
            LaunchedEffect(vaultSheet) {
                if (!Documents.canEditAll()) { scanning = false; return@LaunchedEffect }
                scanning = true; checked = 0; liveFound = emptyList()
                withContext(Dispatchers.IO) { store.findObsidianVaults { name, n, fnd -> scanFolder = name; checked = n; liveFound = fnd } }
                scanning = false
            }
            val found: List<java.io.File>? = if (scanning && liveFound.isEmpty()) null else liveFound
            Text("Obsidian vaults", style = MaterialTheme.typography.labelMedium, color = wonderPalette().secondaryText)
            Panel {
                if (!Documents.canEditAll()) ListRow("Find my Obsidian vaults", subtitle = "Needs all files access to look for them", icon = WonderIcons.Search, tint = Color(0xFF7C4DFF), chevron = true, onClick = { vaultSheet = false; wholePhoneAsk = true })
                else if (found == null) ListRow("Looking for vaults…", subtitle = "Checked $checked folder${if (checked == 1) "" else "s"}" + if (scanFolder.isNotEmpty()) " · now in $scanFolder" else "", icon = WonderIcons.Search, tint = Color(0xFF7C4DFF))
                else if (found!!.isEmpty()) ListRow("No Obsidian vaults found", subtitle = "Open its folder with “Open a folder…” above", icon = WonderIcons.Search, tint = Color(0xFF7C4DFF))
                else found!!.forEachIndexed { i, f -> if (i > 0) PanelDivider(); ListRow(f.name, subtitle = f.path.removePrefix(android.os.Environment.getExternalStorageDirectory().path + "/"), icon = WonderIcons.Folder, tint = Color(0xFF7C4DFF), chevron = true,
                    onClick = { vaultSheet = false; reloadFrom(null, vault = Vault(f.name, "", f.path)) }) }
            }
            if (scanning && liveFound.isNotEmpty()) Text("Still looking… checked $checked folders, ${liveFound.size} found so far", style = MaterialTheme.typography.bodySmall, color = wonderPalette().secondaryText)
            val recent = store.vaults().filter { !ComputerFolders.isSynced(it.path) }
            if (recent.isNotEmpty()) {
                Text("Recent", style = MaterialTheme.typography.labelMedium, color = wonderPalette().secondaryText)
                Panel { recent.forEachIndexed { i, v -> if (i > 0) PanelDivider(); ListRow(v.label, subtitle = if (v.tree.isEmpty()) "Whole phone" else v.path.ifBlank { "Folder" }, icon = WonderIcons.Folder, tint = Color(0xFF4A90E2), onClick = { vaultSheet = false; reloadFrom(null, vault = v) }) } }
            }
        }
    }, confirmButton = { TextButton(onClick = { vaultSheet = false }) { Text("Close") } })
    if (wholePhoneAsk) AccessGuide(SpecialAccess.Kind.ALL_FILES, "Opening the whole phone as one vault needs all files access. Nothing leaves your phone.", onDismiss = { wholePhoneAsk = false }, onGranted = { wholePhoneAsk = false; reloadFrom(null, wholePhone = true) })
    WonderApp(needs = APP_NEEDS,
        appName = "Scribble", about = ABOUT,
        title = when { filter == "pinned" -> "Pinned"; filter == "device" -> "On this phone"; filter == "trash" -> "Trash"; filter.startsWith("folder:") -> filter.removePrefix("folder:"); else -> "Scribble" },
        actions = {
            if (filter != "trash") {
                ToolbarButton(if (listMode) WonderIcons.GridView else WonderIcons.ViewList, if (listMode) "Show as cards" else "Show as a list", { listMode = !listMode; context.prefs("scribble").edit().putBoolean("viewList", listMode).apply() })
                ToolbarButton(WonderIcons.Brush, "New sketch", { newNote(sketch = true) })
                ToolbarButton(WonderIcons.NoteAdd, "New note", { newNote() })
            }
        },
        settings = {
            val sp = store.prefs
            Panel(title = "Notes folder", footer = "Notes are plain Markdown and text files. Pick any folder, such as an Obsidian vault or Documents/Notes, to keep them where other apps and computers can open them.") {
                ListRow(store.fs.label, subtitle = if (!store.usesSharedFolder) "Private to Scribble" else if (store.prefs.getString("path", null) != null && Documents.canEditAll()) "Shared folder · fast direct access" else "Shared folder", icon = WonderIcons.Folder, tint = Color(0xFF4A90E2))
                PanelDivider()
                ListRow("Choose a folder…", icon = WonderIcons.FolderOpen, tint = Color(0xFF2E9E44), chevron = true, onClick = { folderPicker.launch(null) })
                if (store.usesSharedFolder) { PanelDivider(); ListRow("Go back to the private folder", icon = WonderIcons.Lock, tint = Color(0xFF7A7F87), onClick = { reloadFrom(null) }) }
            }
            Panel(title = "Documents on this phone", footer = "With all files access, Scribble lists every text and Markdown file on your phone and saves your edits straight into the original file.") {
                SwitchRow("All files access", Documents.canEditAll(), { allFilesGuide = true }, icon = WonderIcons.Storage, tint = Color(0xFF16A085), help = "Needed to open folders outside Scribble's own.")
            }
            Panel(title = "Editor") {
                var pv by remember { mutableStateOf(store.prefs.getBoolean("openInPreview", false)) }
                var lp by remember { mutableStateOf(store.prefs.getBoolean("livePreview", true)) }
                SwitchRow("Live formatting", lp, { lp = it; store.prefs.edit().putBoolean("livePreview", it).apply() }, subtitle = "Headings, bold, links and tags look formatted while you type, like Obsidian", help = "The Markdown marks stay in your text, faintly, so files open the same in Obsidian.")
                PanelDivider()
                SwitchRow("Tabs", useTabs, { useTabs = it; store.prefs.edit().putBoolean("tabs", it).apply() }, subtitle = "Notes you open stay in a row at the top")
                PanelDivider()
                SwitchRow("Open notes in preview", pv, { pv = it; store.prefs.edit().putBoolean("openInPreview", it).apply() }, subtitle = "Show formatted Markdown first; tap Edit to change it", help = "Opens notes as formatted text first; tap to edit.")
            }
            Panel(title = "Text") {
                var fs by remember { mutableIntStateOf(sp.getInt("fontSize", 16)) }
                Column(Modifier.padding(16.dp, 10.dp)) { Text("Text size: $fs", style = MaterialTheme.typography.labelLarge); Slider(fs.toFloat(), { fs = it.toInt() }, valueRange = 11f..32f, onValueChangeFinished = { sp.edit().putInt("fontSize", fs).apply() }) }
                PanelDivider()
                var ls by remember { mutableIntStateOf(sp.getInt("lineSpacing", 160)) }
                Column(Modifier.padding(16.dp, 10.dp)) { Text("Line spacing: ${ls}%", style = MaterialTheme.typography.labelLarge); Slider(ls.toFloat(), { ls = it.toInt() }, valueRange = 110f..240f, onValueChangeFinished = { sp.edit().putInt("lineSpacing", ls).apply() }) }
                PanelDivider()
                var rules by remember { mutableStateOf(sp.getBoolean("rules", true)) }
                SwitchRow("Ruled paper lines", rules, { rules = it; sp.edit().putBoolean("rules", it).apply() })
                PanelDivider()
                var mono by remember { mutableStateOf(sp.getBoolean("monoEditor", false)) }
                SwitchRow("Typewriter font", mono, { mono = it; sp.edit().putBoolean("monoEditor", it).apply() }, subtitle = "Equal-width letters, good for code and tables")
            }
            Panel(title = "Typing") {
                var ac by remember { mutableStateOf(sp.getBoolean("autoCorrect", true)) }
                SwitchRow("Keyboard autocorrect", ac, { ac = it; sp.edit().putBoolean("autoCorrect", it).apply() })
                PanelDivider()
                var caps by remember { mutableStateOf(sp.getBoolean("caps", true)) }
                SwitchRow("Capitalise sentences", caps, { caps = it; sp.edit().putBoolean("caps", it).apply() })
                PanelDivider()
                var st by remember { mutableStateOf(sp.getBoolean("showStats", true)) }
                var eb by remember { mutableStateOf(sp.getBoolean("editorBar", true)) }
                SwitchRow("Keyboard bar", eb, { eb = it; sp.edit().putBoolean("editorBar", it).apply() }, subtitle = "A row above the keyboard for formatting (bold, headings, links, tasks), and Cursor ▸ for moving, selecting, copying and pasting")
                PanelDivider()
                SwitchRow("Show word count bar", st, { st = it; sp.edit().putBoolean("showStats", it).apply() })
            }
            Panel(title = "Notes") {
                var at by remember { mutableStateOf(sp.getBoolean("autoTitle", false)) }
                SwitchRow("Title new notes with today's date", at, { at = it; sp.edit().putBoolean("autoTitle", it).apply() }, icon = WonderIcons.Today, tint = Color(0xFF1E7FE8))
                PanelDivider()
                var st0 by remember { mutableStateOf(sp.getString("starter", "") ?: "") }
                Column(Modifier.padding(16.dp, 10.dp)) { Text("Text new notes start with", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(st0, { st0 = it; sp.edit().putString("starter", it).apply() }, Modifier.fillMaxWidth(), placeholder = { Text("For example: - [ ] ") }) }
                PanelDivider()
                var cl by remember { mutableIntStateOf(sp.getInt("cardLines", 8)) }
                Column(Modifier.padding(16.dp, 10.dp)) { Text("Lines shown on each note card", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(2, 4, 8, 14).forEach { v -> Chip("$v", cl == v, { cl = v; sp.edit().putInt("cardLines", v).apply() }) } } }
                PanelDivider()
                var sd by remember { mutableIntStateOf(sp.getInt("saveDelay", 350)) }
                Column(Modifier.padding(16.dp, 10.dp)) { Text("Save ${sd / 1000f} s after you stop typing", style = MaterialTheme.typography.labelLarge); Slider(sd.toFloat(), { sd = it.toInt() }, valueRange = 100f..3000f, onValueChangeFinished = { sp.edit().putInt("saveDelay", sd).apply() }) }
            }
        },
        menu = listOfNotNull(
            WonderMenuItem("Today's note", WonderIcons.Today) {
                // One note per day, like Obsidian's daily notes: opens today's, or starts it.
                val title = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy"))
                notes.firstOrNull { it.title == title && it.trashed == 0L }?.let { openId = it.id } ?: newNote("## Plans\n- [ ] \n\n## Notes\n\n", title)
            },
            WonderMenuItem("New from a template…", WonderIcons.Description) { templates = true },
            WonderMenuItem("Import text file", WonderIcons.UploadFile) { importer.launch(arrayOf("text/*", "application/json", "application/xml")) },
            WonderMenuItem("New folder", WonderIcons.CreateNewFolder) { newFolder = true },
            WonderMenuItem(if (sortRecent) "Sort by title" else "Sort by last edited", WonderIcons.Sort) { sortRecent = !sortRecent; context.prefs("scribble").edit().putBoolean("sortRecent", sortRecent).apply() },
            if (filter == "trash") WonderMenuItem("Empty trash", WonderIcons.DeleteSweep, danger = true) { confirmEmpty = true } else null,
            if (filter.startsWith("folder:")) WonderMenuItem("Delete this folder", WonderIcons.Delete, danger = true) {
                val f = filter.removePrefix("folder:")
                notes.filter { it.folder == f }.forEach { upsert(it.copy(folder = "")) }
                folders = folders - f; filter = "all"; scope.launch(saver) { store.removeFolder(f) }
            } else null,
        ),
    ) {
        toast.value = LocalToast.current
        val p = wonderPalette()
        val shown = remember(notes.toList(), filter, query, sortRecent) {
            notes.filter { n ->
                when {
                    filter == "trash" -> n.trashed > 0
                    n.trashed > 0 -> false
                    filter == "pinned" -> n.pinned
                    filter.startsWith("folder:") -> n.folder == filter.removePrefix("folder:")
                    else -> true
                } && (query.isBlank() || n.title.contains(query, true) || n.body.contains(query, true))
            }.sortedWith(compareByDescending<Note> { it.pinned && filter != "trash" }.then(if (sortRecent) compareByDescending { it.updated } else compareBy { it.displayTitle.lowercase() }))
        }
        // Once you are a few notes down, what is about folders makes room for the notes; back at the top it returns. The gap between the two
        // keeps it from flickering when the extra room itself moves the list.
        var deep by remember { mutableStateOf(false) }
        LaunchedEffect(listMode) { snapshotFlow { if (listMode) homeList.firstVisibleItemIndex to homeList.firstVisibleItemScrollOffset else homeGrid.firstVisibleItemIndex to homeGrid.firstVisibleItemScrollOffset }.collect { (i, o) -> if (i >= 3) deep = true else if (i == 0 && o < 30) deep = false } }
        Column(Modifier.fillMaxSize()) {
            strip()
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SearchField(query, { query = it }, "Search notes")
                androidx.compose.animation.AnimatedVisibility(!deep || filter == "device") { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vaultSheet = true }.background((if (synced != null) OnComputerColor else p.accent).copy(alpha = if (synced != null) .16f else .10f)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (synced != null) ComputerGlyph(Modifier.size(24.dp), OnComputerColor) else androidx.compose.material3.Icon(WonderIcons.FolderOpen, null, tint = p.accent)
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(store.fs.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(if (synced != null) synced.status + " · tap to switch" else if (store.usesSharedFolder) "Open folder · tap to switch or open another" else "Private to Scribble · tap to open any folder", style = MaterialTheme.typography.bodySmall, color = p.secondaryText, maxLines = 2)
                    }
                    androidx.compose.material3.Icon(WonderIcons.ExpandMore, null, tint = p.secondaryText)
                }
                if (synced?.old == true) WButton("Update Ripple on ${synced.computer}", { updating = synced }, Modifier.fillMaxWidth(), icon = WonderIcons.Download, kind = ButtonKind.Primary)
                // One tap to the computer's folders until one is open.
                if (synced == null && ComputerFolders.installed(context)) WButton(computerFolders.folders.firstOrNull()?.let { "Open “${it.name}” from ${it.computer}" } ?: "Open a folder from your computer",
                    { computerFolders.folders.firstOrNull()?.let { openVault.value(File(it.local)) } ?: run { picking = true } }, Modifier.fillMaxWidth(), icon = WonderIcons.FolderOpen, kind = ButtonKind.Primary)
                // Still on the private folder? Offer the Obsidian vault on this phone by name, one tap to open it.
                if (!store.usesSharedFolder && !context.prefs("scribble").getBoolean("vaultHintHidden", false)) {
                    var vaultHint by remember { mutableStateOf<java.io.File?>(null) }
                    var hidden by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { if (Documents.canEditAll()) vaultHint = withContext(Dispatchers.IO) { store.findObsidianVaults().firstOrNull() } }
                    if (!hidden) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF7C4DFF).copy(alpha = .14f)).padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(WonderIcons.Hub, null, tint = Color(0xFF7C4DFF))
                        Column(Modifier.padding(start = 10.dp).weight(1f).clickable {
                            val v = vaultHint
                            if (v != null) reloadFrom(null, vault = Vault(v.name, "", v.path)) else vaultSheet = true
                        }.padding(vertical = 6.dp)) {
                            Text(vaultHint?.let { "Open “${it.name}”" } ?: "Use your Obsidian vault", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(vaultHint?.let { "Your Obsidian vault, found on this phone. Edits go straight into its files" } ?: "Open its folder and Scribble works on the same files", style = MaterialTheme.typography.bodySmall, color = p.secondaryText, maxLines = 2)
                        }
                        TextButton(onClick = { hidden = true; context.prefs("scribble").edit().putBoolean("vaultHintHidden", true).apply() }) { Text("Hide") }
                    }
                }
                } }
                Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("All notes", filter == "all", { filter = "all" }, WonderIcons.Notes)
                    Chip("Pinned", filter == "pinned", { filter = "pinned" }, WonderIcons.PushPin)
                    Chip("On this phone", filter == "device", { filter = "device" }, WonderIcons.PhoneAndroid)
                    folders.forEach { f -> Chip(f, filter == "folder:$f", { filter = "folder:$f" }, WonderIcons.Folder) }
                    Chip("New folder", false, { newFolder = true }, WonderIcons.Add)
                    Chip("Trash", filter == "trash", { filter = "trash" }, WonderIcons.Delete)
                }
                if (filter != "trash" && filter != "device") Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("View", style = MaterialTheme.typography.labelMedium, color = p.secondaryText)
                    fun view(list: Boolean) { listMode = list; context.prefs("scribble").edit().putBoolean("viewList", list).apply() }
                    Chip("Cards", !listMode, { view(false) }, WonderIcons.GridView)
                    Chip("List", listMode, { view(true) }, WonderIcons.ViewList)
                }
            }
            if (filter == "device") DeviceDocuments(query, needAccess = { allFilesGuide = true }) { path ->
                scope.launch {
                    val doc = withContext(Dispatchers.IO) { Documents.open(path) }
                    if (doc == null) toast.value("Couldn't open that file") else { externals.removeAll { it.id == doc.id }; externals.add(doc); openId = doc.id }
                }
            }
            else if (!loaded) LoadingPane("Opening your notes", detail = "Reading your notes folder")
            else if (shown.isEmpty()) EmptyState(
                when { query.isNotBlank() -> "No matches"; filter == "trash" -> "Trash is empty"; filter == "pinned" -> "Nothing pinned"; else -> "No notes yet" },
                when { query.isNotBlank() -> "No note contains “$query”."; filter == "trash" -> "Deleted notes stay here for 30 days."; filter == "pinned" -> "Pin a note from its toolbar to keep it on top."; else -> "Write a note, start a checklist or draw a sketch." },
                action = if (filter != "trash" && query.isBlank()) ({ WButton("New note", { newNote() }, icon = WonderIcons.NoteAdd, kind = ButtonKind.Primary) }) else null
            ) else if (listMode) LazyColumn(Modifier.fillMaxSize(), state = homeList, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // List view: swipe right to pin or unpin, left to move to the trash (with Undo).
                items(shown, key = { it.id }) { n -> Box(Modifier.animateItemPlacement()) {
                    val card = @Composable { NoteCard(n, store, onClick = { if (n.trashed == 0L) openId = n.id }, trash = n.trashed > 0,
                        onRestore = { val r = n.copy(trashed = 0L); val i = notes.indexOfFirst { it.id == n.id }; if (i >= 0) notes[i] = r; scope.launch(Dispatchers.IO) { store.restore(r) } },
                        onDeleteForever = { notes.remove(n); scope.launch(Dispatchers.IO) { store.deleteForever(n) } },
                        onPin = { upsert(n.copy(pinned = !n.pinned)) },
                        onTrash = { upsert(n.copy(trashed = System.currentTimeMillis())); toast.value("Moved to the Trash. You can restore it from there for 30 days") }) }
                    if (n.trashed > 0L) card() else SwipeActions(
                        start = SwipeAction(if (n.pinned) "Unpin" else "Pin", WonderIcons.PushPin, Color(0xFFE39A12)) { upsert(n.copy(pinned = !n.pinned)) },
                        end = SwipeAction("Trash", WonderIcons.Delete, p.danger, destructive = true) { upsert(n.copy(trashed = System.currentTimeMillis())); toast.value("Moved to the Trash. You can restore it from there for 30 days") },
                        modifier = Modifier.clip(RoundedCornerShape(p.panelRadius + 4.dp))) { card() }
                }}
            } else LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(160.dp), Modifier.fillMaxSize(), state = homeGrid, contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalItemSpacing = 10.dp) {
                // No animateItemPlacement here: in this kind of grid it leaves cards drawn where they were when their neighbours' heights
                // change or the grid scrolls, so they lay over each other and some never came into view.
                items(shown, key = { it.id }) { n -> Box {
                    NoteCard(n, store, onClick = { if (n.trashed == 0L) openId = n.id }, trash = n.trashed > 0,
                        onRestore = { val r = n.copy(trashed = 0L); val i = notes.indexOfFirst { it.id == n.id }; if (i >= 0) notes[i] = r; scope.launch(Dispatchers.IO) { store.restore(r) } },
                        onDeleteForever = { notes.remove(n); scope.launch(Dispatchers.IO) { store.deleteForever(n) } },
                        onPin = { upsert(n.copy(pinned = !n.pinned)) },
                        onTrash = { upsert(n.copy(trashed = System.currentTimeMillis())); toast.value("Moved to the Trash. You can restore it from there for 30 days") })
                }}
            }
        }
    }
    if (templates) WonderDialog(onDismissRequest = { templates = false }, title = { Text("New from a template") }, text = {
        Panel { TEMPLATES.forEachIndexed { i, (name, icon, body) -> if (i > 0) PanelDivider()
            ListRow(name, subtitle = body.lineSequence().filter { it.isNotBlank() }.take(2).joinToString(" · ").take(60), icon = icon, tint = wonderPalette().accent, onClick = { templates = false; newNote(body, if (name == "Meeting") "Meeting " + java.time.LocalDate.now() else "") }) } }
    }, confirmButton = { TextButton(onClick = { templates = false }) { Text("Cancel") } })
    if (confirmEmpty) ConfirmDialog("Empty trash?", "Notes in the trash will be deleted permanently.", "Empty trash", onConfirm = {
        notes.filter { it.trashed > 0 }.forEach { n -> notes.remove(n); scope.launch(Dispatchers.IO) { store.deleteForever(n) } }
    }, onDismiss = { confirmEmpty = false }, danger = true)
    drawer()
}

private fun readText(context: Context, uri: Uri): Pair<String, String> {
    val data = context.contentResolver.openInputStream(uri)!!.use { input ->
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (true) { val n = input.read(buf); if (n < 0) break; if (out.size() + n > 2 * 1024 * 1024) throw IllegalStateException("That file is larger than 2 MB"); out.write(buf, 0, n) }
        out.toByteArray()
    }
    val text = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString()
    }.getOrElse { String(data, Charsets.ISO_8859_1) }.removePrefix("﻿")
    return text to context.displayName(uri).substringBeforeLast('.')
}

private fun paper(n: Note, dark: Boolean) = Color(if (dark) NOTE_COLORS[n.color.coerceIn(0, 5)].second else NOTE_COLORS[n.color.coerceIn(0, 5)].first)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteCard(n: Note, store: NoteStore, onClick: () -> Unit, trash: Boolean, onRestore: () -> Unit, onDeleteForever: () -> Unit, onPin: () -> Unit, onTrash: () -> Unit) {
    val p = wonderPalette()
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(p.panelRadius)
    Box {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(paper(n, p.dark)).border(1.dp, p.panelBorder, shape)
                .combinedClickable(onClick = { if (trash) menu = true else onClick() }, onLongClick = { menu = true }).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(n.displayTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (n.pinned) Icon(WonderIcons.PushPin, "Pinned", Modifier.size(16.dp), tint = p.accent)
            }
            if (n.sketch) {
                val bmp = produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, n.updated) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { store.sketchBitmap(n)?.let { b -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } }.getOrNull() } }.value
                // The same height before and after the picture is there, so the cards below don't jump.
                Box(Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                    if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    else Icon(WonderIcons.Brush, null, tint = p.secondaryText)
                }
            } else if (n.preview.isNotBlank()) Text(n.preview, style = MaterialTheme.typography.bodyMedium, color = p.text.copy(alpha = .8f), maxLines = LocalContext.current.prefs("scribble").getInt("cardLines", 8), overflow = TextOverflow.Ellipsis)
            n.checklist?.let { (done, total) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AquaProgress(done.toFloat() / total, Modifier.weight(1f))
                    Text("  $done/$total", style = MaterialTheme.typography.labelSmall, color = p.secondaryText)
                }
            }
            Row {
                if (n.folder.isNotEmpty()) Text(n.folder + " · ", style = MaterialTheme.typography.labelSmall, color = p.accent)
                Text(relativeTime(n.updated), style = MaterialTheme.typography.labelSmall, color = p.secondaryText)
            }
        }
        DropdownMenu(menu, { menu = false }, Modifier.background(p.panel)) { MenuBack { menu = false };
            if (trash) {
                DropdownMenuItem({ Text("Restore") }, { menu = false; onRestore() }, leadingIcon = { Icon(WonderIcons.Restore, null) })
                DropdownMenuItem({ Text("Delete forever", color = p.danger) }, { menu = false; onDeleteForever() }, leadingIcon = { Icon(WonderIcons.Delete, null, tint = p.danger) })
            } else {
                DropdownMenuItem({ Text(if (n.pinned) "Unpin" else "Pin") }, { menu = false; onPin() }, leadingIcon = { Icon(WonderIcons.PushPin, null) })
                DropdownMenuItem({ Text("Open") }, { menu = false; onClick() }, leadingIcon = { Icon(WonderIcons.Edit, null) })
                DropdownMenuItem({ Text("Delete", color = p.danger) }, { menu = false; onTrash() }, leadingIcon = { Icon(WonderIcons.Delete, null, tint = p.danger) })
            }
        }
    }
}

/* ------------------------------------------ text editor --------------------------------------- */

/** Counts words without building a list of them (this runs on every key press). */
fun countWords(t: String): Int {
    // Same rule as Note.words: a run of non-space characters counts if it has a letter or digit in it.
    var n = 0; var inWord = false; var counted = false
    for (c in t) {
        if (c.isWhitespace()) { inWord = false; continue }
        if (!inWord) { inWord = true; counted = false }
        if (!counted && c.isLetterOrDigit()) { n++; counted = true }
    }
    return n
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NoteEditor(note: Note, onComputer: Boolean, folders: List<String>, allNotes: List<Note>, onOpenLink: (String) -> Unit, onChange: (Note) -> Unit, onClose: () -> Unit, onDelete: () -> Unit, onClash: (Note, String) -> Unit = { _, _ -> }, onSynced: String? = null, syncWaiting: Boolean = false, saving: Boolean = false, failed: Boolean = false, strip: @Composable () -> Unit = {}, onNewFolder: (String) -> Unit) {
    val context = LocalContext.current
    var title by remember(note.id) { mutableStateOf(note.title) }
    // Opens where you left it: scrolled to the same place, with the cursor where it was.
    val place = remember { Places.get(context, note.id) }
    var body by remember(note.id) { mutableStateOf(TextFieldValue(note.body, TextRange(place.second.coerceIn(0, note.body.length)))) }
    val undo = remember(note.id) { ArrayDeque<TextFieldValue>() }
    val redo = remember(note.id) { ArrayDeque<TextFieldValue>() }
    var lastSnap by remember(note.id) { mutableLongStateOf(0L) }
    var current by remember(note.id) { mutableStateOf(note) }
    var find by remember { mutableStateOf(false) }
    var colorMenu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var remind by remember { mutableStateOf(false) }
    var reminderAt by remember(note.id) { mutableLongStateOf(Reminders.at(context, note.id)) }
    var tick by remember { mutableIntStateOf(0) }
    var selecting by remember(note.id) { mutableStateOf(false) }
    var anchor by remember(note.id) { mutableIntStateOf(0) }
    var bodyFocused by remember { mutableStateOf(false) }
    // Tables are edited as grids, which splits the note into separate fields. To select across a table the note is shown
    // as one field (tables as their Markdown text) until you switch back.
    var tablesAsText by remember(note.id) { mutableStateOf(false) }
    val bodyFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var singleFocused by remember { mutableStateOf(false) }
    // Which piece of a note split by tables has focus. Each piece reports its own focus, so a piece that is not focused
    // must not clear the flag for the one that is.
    var focusedSeg by remember { mutableIntStateOf(-1) }
    var insertOpen by remember { mutableStateOf(false) }
    var cursorKeys by rememberSaveable { mutableStateOf(false) }
    val linkTitles = remember(allNotes.size) { allNotes.filter { it.trashed == 0L && it.id != note.id && !it.sketch }.sortedByDescending { it.updated }.map { it.displayTitle } }
    val insertScope = rememberCoroutineScope()
    val bodyScroll = rememberScrollState(place.first)
    // Decided when the note opens (or grows well past it), so the page doesn't change under your hands.
    var long by remember(note.id) { mutableStateOf(isLong(note.body)) }
    LaunchedEffect(body.text.length / 2000) { if (!long && body.text.length > LONG_NOTE * 2) long = isLong(body.text) }
    val longState = remember(note.id) { LongEditorState() }
    // Since you came back: until you touch the page or write, it stays where you left it.
    var away by remember(note.id) { mutableStateOf<Pair<Int, TextFieldValue>?>(null) }
    // For keeping the cursor in view: the scrolled page, the field that has the cursor (and its layout), and how much of the page shows.
    var page by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var bodyAt by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var segLayout by remember { mutableStateOf<Pair<Int, androidx.compose.ui.text.TextLayoutResult>?>(null) }
    val segAt = remember { HashMap<Int, androidx.compose.ui.layout.LayoutCoordinates>() }
    var visible by remember { mutableIntStateOf(0) }
    var bodyLayout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val titleFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(note.id) { if (note.title.isEmpty() && note.body.isEmpty()) runCatching { delay(150); titleFocus.requestFocus() } }
    // What was handed over for saving and hasn't come back as [note] yet: seeing that is no news from elsewhere.
    val sent = remember(note.id) { ArrayDeque<String>() }
    fun hand() { sent.addLast(current.body); if (sent.size > 50) sent.removeFirst(); onChange(current) }
    LaunchedEffect(title, body.text) {
        if (title == current.title && body.text == current.body) return@LaunchedEffect
        delay(context.prefs("scribble").getInt("saveDelay", 350).toLong())
        current = current.copy(title = title, body = body.text, updated = System.currentTimeMillis())
        hand()
    }
    // Leaving (Back, another app, screen off) saves the last words at once instead of after the usual pause.
    fun flush() {
        if (title == current.title && body.text == current.body) return
        current = current.copy(title = title, body = body.text, updated = System.currentTimeMillis()); hand()
    }
    val editing = rememberIsResumed()
    var preview by rememberSaveable(note.id) { mutableStateOf(note.body.isNotBlank() && context.prefs("scribble").getBoolean("openInPreview", false)) }
    fun leave() { flush(); Places.set(context, note.id, if (long && !preview) longState.at else bodyScroll.value, body.selection.start) }
    LaunchedEffect(editing) {
        if (!editing) { leave(); away = bodyScroll.value to body; longState.holdHere(); return@LaunchedEffect }
        // The focus and the keyboard come back one after the other, and each used to scroll to the cursor, which was often at the very end.
        val (at, was) = away ?: return@LaunchedEffect
        val end = android.os.SystemClock.uptimeMillis() + 1500
        while (away != null && body === was && android.os.SystemClock.uptimeMillis() < end) { if (bodyScroll.value != at) bodyScroll.scrollTo(at); androidx.compose.runtime.withFrameNanos { } }
    }
    // Also when another tab or a linked note takes its place.
    DisposableEffect(Unit) { onDispose { leave() } }
    // The file changed on the computer while it is open here: show it, keeping the cursor and anything just typed.
    LaunchedEffect(note) {
        val own = sent.lastIndexOf(note.body)
        if (own >= 0) {
            // An own save, perhaps an older one than the last (the screen can lag behind): taken for a change it would undo what was typed since.
            repeat(own + 1) { sent.removeFirst() }
            if (note.body != current.body) return@LaunchedEffect
        }
        if (note.body != current.body) {
            val text = mergeEdits(current.body, body.text, note.body)
            if (text == null) onClash(note, note.body)
            else if (text != body.text) body = TextFieldValue(text, TextRange(moveCursor(body.text, text, body.selection.start), moveCursor(body.text, text, body.selection.end)))
        }
        if (title == current.title) title = note.title
        current = note
    }
    fun update(n: Note) { current = n.copy(title = title, body = body.text); hand() }
    fun setBody(v: TextFieldValue, snapshot: Boolean = true) {
        val now = System.currentTimeMillis()
        if (snapshot && v.text != body.text && (now - lastSnap > 800 || undo.isEmpty())) { undo.addLast(body); if (undo.size > 200) undo.removeFirst()
            // A long note would fill the memory with copies of itself.
            while (undo.size > 5 && undo.size.toLong() * v.text.length > 12_000_000) undo.removeFirst()
             redo.clear(); lastSnap = now }
        body = v; tick++
    }
    fun insertText(t: String) {
        val at = body.selection
        setBody(TextFieldValue(body.text.replaceRange(at.min, at.max, t), TextRange(at.min + t.length)))
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) insertScope.launch { val md = withContext(Dispatchers.IO) { NoteImages.add(context, u) }; if (md != null) insertText("\n$md\n") }
    }
    fun pasteHere() {
        val clip = clipboardText(context) ?: return
        val at = body.selection
        val merged = TextFieldValue(body.text.replaceRange(at.min, at.max, clip), TextRange(at.min + clip.length))
        setBody(convertPastedTable(body, merged, context) ?: merged)
    }
    fun copySelection(cut: Boolean) {
        val sel = body.selection
        if (sel.collapsed) return
        context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Scribble", body.text.substring(sel.min, sel.max)))
        if (cut) setBody(TextFieldValue(body.text.removeRange(sel.min, sel.max), TextRange(sel.min)))
    }
    // Keep the line you are on in view, whether you type, use the arrow buttons or the keyboard slides up. Runs again when the text has
    // been laid out: it used to look only at the layout from before the key press, so a new line stayed under the keyboard.
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    val focusedSince = remember(bodyFocused) { android.os.SystemClock.uptimeMillis() }
    LaunchedEffect(body.selection.end, bodyLayout, segLayout, visible, bodyFocused) {
        if (!bodyFocused || visible <= 0 || long) return@LaunchedEffect
        away?.let { if (it.second === body) return@LaunchedEffect else away = null }
        // A tap gives the page focus first and moves the cursor there a moment later: going to the old place in between made the page lurch.
        delay(250 - (android.os.SystemClock.uptimeMillis() - focusedSince))
        val inSeg = focusedSeg >= 0
        val lay = (if (inSeg) segLayout?.takeIf { it.first == focusedSeg }?.second else bodyLayout) ?: return@LaunchedEffect
        val field = (if (inSeg) segAt[focusedSeg] else bodyAt)?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val pg = page?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val from = if (inSeg) splitSegments(body.text).getOrNull(focusedSeg)?.start ?: return@LaunchedEffect else 0
        val r = runCatching { lay.getCursorRect((body.selection.end - from).coerceIn(0, lay.layoutInput.text.length)) }.getOrNull() ?: return@LaunchedEffect
        val top = pg.localPositionOf(field, Offset(0f, r.top)).y; val bottom = top + r.height
        val m = margin.coerceAtMost(visible / 4f)
        val to = when { bottom + m > bodyScroll.value + visible -> bottom + m - visible; top - m / 2 < bodyScroll.value -> top - m / 2; else -> return@LaunchedEffect }
        bodyScroll.animateScrollTo(to.toInt().coerceAtLeast(0), androidx.compose.animation.core.tween(80))
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(((if (title.isNotBlank()) "# $title\n\n" else "") + body.text).toByteArray()) }
        }
    }
    // Writing: the scene slows right down so it never pulls at your eye, and every hundred words you add gets a small burst.
    SceneMoodEffect(SceneMood(energy = .4f, glyphs = listOf("✎", "¶", "•", "·")))
    val wordCount = if (!long) remember(body.text) { countWords(body.text) } else produceState(remember(note.id) { countWords(note.body) }, body.text) { delay(400); value = withContext(Dispatchers.Default) { countWords(body.text) } }.value
    // Read through once the text rests, not at every letter.
    val ticks by produceState(if (long) null else current.checklist, current.body) { if (long) delay(400); val n = current; value = withContext(Dispatchers.Default) { n.checklist } }
    val heads by produceState(emptyList<Head>(), body.text) { if (value.isNotEmpty()) delay(300); value = withContext(Dispatchers.Default) { headsOf(body.text) } }
    val hundreds = wordCount / 100
    var bestHundreds by remember(note.id) { mutableIntStateOf(hundreds) }
    LaunchedEffect(hundreds) { if (hundreds > bestHundreds) { bestHundreds = hundreds; WonderMood.celebrate(listOf("${hundreds * 100}", "✎", "✦")) } }
    // Each letter you type floats up through the scene and fades, and the pages drift faster while you are writing.
    var lastLen by remember(note.id) { mutableIntStateOf(body.text.length) }
    LaunchedEffect(body.text) {
        val txt = body.text
        if (txt.length == lastLen + 1) { val at = (body.selection.start - 1).coerceIn(0, txt.length - 1); SceneFeed.typed(txt[at]) }
        lastLen = txt.length
    }
    WonderApp(
        appName = "Scribble", about = ABOUT, title = "", onBack = { flush(); onClose() },
        actions = {
            ToolbarButton(WonderIcons.Undo, "Undo", { if (undo.isNotEmpty()) { redo.addLast(body); body = undo.removeLast(); tick++ } }, enabled = tick >= 0 && undo.isNotEmpty())
            ToolbarButton(WonderIcons.Redo, "Redo", { if (redo.isNotEmpty()) { undo.addLast(body); body = redo.removeLast(); tick++ } }, enabled = tick >= 0 && redo.isNotEmpty())
            ToolbarButton(if (preview) WonderIcons.Edit else WonderIcons.Visibility, if (preview) "Edit" else "Preview", { preview = !preview })
            if (!preview) ToolbarButton(WonderIcons.Add, "Insert", { insertOpen = true })
            if (!preview) ToolbarButton(WonderIcons.CheckCircle, "Checklist item", {
                val (t, c) = toggleCheck(body.text, body.selection.start); setBody(TextFieldValue(t, TextRange(c)))
            })
            ToolbarButton(WonderIcons.PushPin, if (current.pinned) "Unpin" else "Pin", { update(current.copy(pinned = !current.pinned)) }, tint = if (current.pinned) wonderPalette().accent else null)
        },
        menu = listOf(
            WonderMenuItem(if (reminderAt > 0) "Reminder: " + Reminders.label(reminderAt) else "Remind me", WonderIcons.Notifications) { remind = true },
            WonderMenuItem("Share", WonderIcons.Share) {
                context.launchSafely(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, (if (title.isNotBlank()) "$title\n\n" else "") + body.text), "Share note")) {}
            },
            WonderMenuItem("Find and replace", WonderIcons.Search) { find = true },
            WonderMenuItem("Paper colour", WonderIcons.Palette) { colorMenu = true },
            WonderMenuItem(if (current.folder.isEmpty()) "Move to folder" else "Folder: ${current.folder}", WonderIcons.DriveFileMove) { folderMenu = true },
            WonderMenuItem("Print or save as PDF", WonderIcons.Print) { NotePrinter.print(context, title.ifBlank { current.displayTitle }, body.text) },
            WonderMenuItem("Export as file", WonderIcons.Download) { exporter.launch((title.ifBlank { current.displayTitle }).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".md") },
            WonderMenuItem("Move to trash", WonderIcons.Delete, danger = true) { flush(); onDelete() },
        )
    ) {
        val noteToast = LocalToast.current
        if (remind) ReminderDialog(current.id, title.ifBlank { current.displayTitle }, onDismiss = { remind = false; reminderAt = Reminders.at(context, current.id) }) { noteToast(it) }
        val p = wonderPalette()
        val bg = paper(current, p.dark)
        val sp0 = context.prefs("scribble")
        // The paper is a little see-through, so the scene behind (and the letters you type floating up in it) shows faintly.
        Column(Modifier.fillMaxSize().background(bg.copy(alpha = .8f))) {
            strip()
            // Whether this is on a computer and has arrived there. Above the page, so it is there however far you have scrolled.
            if (onSynced != null) OnComputerBadge(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp), onSynced, syncWaiting)
            val sp = sp0
            val fontPx = sp.getInt("fontSize", 16)
            val ruled = p.text.copy(alpha = if (p.dark) .08f else .07f)
            val live = remember(p, fontPx, sp.getBoolean("livePreview", true)) { if (sp.getBoolean("livePreview", true)) LiveMarkdown(p, fontPx) else androidx.compose.ui.text.input.VisualTransformation.None }
            val onBody: (TextFieldValue) -> TextFieldValue = { v ->
                val cont = continueList(body.text, v.text, v.selection.start)
                val table = if (cont == null) convertPastedTable(body, v, context) else null
                (if (cont != null) TextFieldValue(cont.first, TextRange(cont.second)) else table ?: v).also { setBody(it) }
            }
            val top: @Composable () -> Unit = {
                BasicTextField(title, { title = it.take(200).replace("\n", "") }, Modifier.fillMaxWidth().focusRequester(titleFocus),
                    textStyle = MaterialTheme.typography.headlineSmall.copy(color = p.text, fontWeight = FontWeight.SemiBold),
                    cursorBrush = SolidColor(p.accent), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    decorationBox = { inner -> if (title.isEmpty()) Text("Title", style = MaterialTheme.typography.headlineSmall, color = p.secondaryText.copy(alpha = .6f)); inner() })
                Text(DateUtils.formatDateTime(context, current.updated, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR), style = MaterialTheme.typography.labelSmall, color = p.secondaryText, modifier = Modifier.padding(vertical = 6.dp))
            }
            val links: @Composable () -> Unit = {
                // Backlinks, like Obsidian: every note that links here, while you edit as well as in preview.
                val me = (title.ifBlank { current.displayTitle }).lowercase()
                // Worked out off the main thread: scanning a big vault on every autosave froze typing (12-04 ANR report).
                val back by produceState(emptyList<Note>(), allNotes.size, me) {
                    val all = allNotes.toList(); val id = current.id
                    value = withContext(Dispatchers.Default) { all.filter { it.id != id && it.trashed == 0L && me in it.links } }
                }
                if (back.isNotEmpty()) {
                    Spacer(Modifier.height(24.dp)); SectionLabel("Linked from ${back.size} note${if (back.size == 1) "" else "s"}")
                    back.forEach { b -> Text("↩ " + b.displayTitle, Modifier.clickable { onOpenLink(b.displayTitle) }.padding(vertical = 6.dp), color = p.accent, style = MaterialTheme.typography.bodyLarge) }
                }
            }
            if (long && !preview) Box(Modifier.weight(1f).fillMaxWidth()) {
                // The very same letters as in the usual editor, so a note doesn't change its looks when it gets long.
                val usual = MaterialTheme.typography.bodyLarge; val density = androidx.compose.ui.platform.LocalDensity.current
                val sizePx = with(density) { fontPx.sp.toPx() }
                val spacing = usual.letterSpacing.let { if (it.isSp) with(density) { it.toPx() } / sizePx else if (it.isEm) it.value else 0f }
                val face by androidx.compose.ui.platform.LocalFontFamilyResolver.current.resolve(if (sp.getBoolean("monoEditor", false)) androidx.compose.ui.text.font.FontFamily.Monospace else usual.fontFamily, usual.fontWeight ?: FontWeight.Normal)
                LongEditor(longState, body, place.first, live as? LiveMarkdown, LongLook(p.text.toArgb(), p.accent.toArgb(), if (sp.getBoolean("rules", true)) ruled.toArgb() else 0, fontPx.toFloat(), sizePx, spacing, face as? android.graphics.Typeface ?: android.graphics.Typeface.DEFAULT, sp.getInt("lineSpacing", 160), sp.getBoolean("caps", true), sp.getBoolean("autoCorrect", true), with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.roundToPx() }),
                    { v -> if (v.text == body.text) { body = v; v } else onBody(v) }, { bodyFocused = it }, Modifier.fillMaxSize(),
                    above = { Column(Modifier.padding(top = 12.dp)) { top(); if (remember(note.id) { splitSegments(note.body).any { it.table } }) Text("This note is long, so its tables are shown as text here. The preview shows them as tables.", Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = p.secondaryText) } },
                    below = { Column(Modifier.padding(bottom = 12.dp)) { links() } })
                SideScroller({ if (longState.max > 0) longState.at.toFloat() / longState.max else 0f }, { if (longState.high <= 0) 0f else longState.high.toFloat() / (longState.max + longState.high) }, rememberMoving { longState.at }, heads, { longState.where(it.at) }, { longState.to((it * longState.max).toInt()) }, Modifier.fillMaxWidth())
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().onSizeChanged { visible = it.height }.pointerInput(note.id) { awaitEachGesture { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); away = null } }.verticalScroll(bodyScroll).onGloballyPositioned { page = it }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                top()
                val lineHeight = (fontPx * sp.getInt("lineSpacing", 160) / 100f).sp
                val showRules = sp.getBoolean("rules", true)
                val mono = sp.getBoolean("monoEditor", false)
                if (preview) {
                    MarkdownView(body.text, onToggle = { line -> setBody(TextFieldValue(toggleLine(body.text, line))) }, onLink = onOpenLink, onReplace = { setBody(TextFieldValue(it)) })
                } else {
                    val segs = remember(body.text) { splitSegments(body.text) }
                    val hasTables = segs.any { it.table }
                    val sel = body.selection
                    val crossesTable = hasTables && !sel.collapsed && segs.none { !it.table && sel.min >= it.start && sel.max <= it.end }
                    val single = !hasTables || tablesAsText || crossesTable
                    LaunchedEffect(single, hasTables) {
                        // The field that had focus has just been replaced; hand focus to the whole-note field so the selection shows.
                        if (single && hasTables) repeat(20) { k ->
                            androidx.compose.runtime.withFrameNanos { }
                            if (singleFocused) return@LaunchedEffect
                            runCatching { bodyFocus.requestFocus() }
                            delay(40)
                        }
                    }
                    // Inserting or pasting a table splits the note into new pieces; move focus to the piece that holds the cursor,
                    // or the next key press would land in whichever piece happened to have focus before.
                    val segFocus = remember(segs.size) { List(segs.size) { androidx.compose.ui.focus.FocusRequester() } }
                    LaunchedEffect(segs.size, single) {
                        val at = segs.indexOfLast { !it.table && body.selection.start in it.start..it.end }
                        if (single || focusedSeg < 0 || at < 0 || at == focusedSeg) return@LaunchedEffect
                        androidx.compose.runtime.withFrameNanos { }
                        runCatching { segFocus[at].requestFocus() }
                    }
                    if (single && hasTables) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(10.dp)).background(p.accent.copy(alpha = .12f)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Tables show as text so you can select across them", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = p.text)
                        TextButton(onClick = { tablesAsText = false; setBody(body.copy(selection = TextRange(sel.max)), snapshot = false) }) { Text("Show tables") }
                    }
                    if (single) BasicTextField(body, { onBody(it) }, Modifier.fillMaxWidth().defaultMinSize(minHeight = 400.dp).focusRequester(bodyFocus).onGloballyPositioned { bodyAt = it }.onFocusChanged { bodyFocused = it.isFocused; singleFocused = it.isFocused }.drawBehind {
                    // A rule under each real line of text (headings are taller), then evenly spaced below the last one.
                    val step = fontPx.sp.toPx() * sp.getInt("lineSpacing", 160) / 100f
                    val lay = bodyLayout
                    var y = step - 2
                    if (showRules && lay != null && lay.lineCount > 0) {
                        for (i in 0 until lay.lineCount) { val b = lay.getLineBottom(i) - 2; drawLine(ruled, Offset(0f, b), Offset(size.width, b), 1.5f) }
                        y = lay.getLineBottom(lay.lineCount - 1) - 2 + step
                    }
                    if (showRules) while (y < size.height) { drawLine(ruled, Offset(0f, y), Offset(size.width, y), 1.5f); y += step }
                }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text, lineHeight = lineHeight, fontSize = fontPx.sp, fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else MaterialTheme.typography.bodyLarge.fontFamily), cursorBrush = SolidColor(p.accent), onTextLayout = { bodyLayout = it }, visualTransformation = live,
                    keyboardOptions = KeyboardOptions(capitalization = if (sp.getBoolean("caps", true)) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, autoCorrect = sp.getBoolean("autoCorrect", true)),
                    decorationBox = { inner -> if (body.text.isEmpty()) Text("Start writing…", style = MaterialTheme.typography.bodyLarge, color = p.secondaryText.copy(alpha = .6f)); inner() })
                    else Column(Modifier.fillMaxWidth()) {
                        segs.forEachIndexed { i, sg ->
                            val raw = body.text.substring(sg.start, sg.end)
                            if (sg.table) TableEditor(raw.trimEnd('\n')) { md ->
                                val keep = raw.length - raw.trimEnd('\n').length
                                val nt = body.text.replaceRange(sg.start, sg.end, md + "\n".repeat(keep))
                                setBody(TextFieldValue(nt, TextRange(body.selection.start.coerceAtMost(nt.length), body.selection.end.coerceAtMost(nt.length))))
                            } else {
                                val shown = if (i + 1 < segs.size && segs[i + 1].table) raw.removeSuffix("\n") else raw
                                val inSeg = body.selection.start in sg.start..sg.end && segs.indexOfLast { !it.table && body.selection.start in it.start..it.end } == i
                                val local = if (inSeg) TextRange((body.selection.start - sg.start).coerceIn(0, shown.length), (body.selection.end - sg.start).coerceIn(0, shown.length)) else TextRange.Zero
                                BasicTextField(TextFieldValue(shown, local), { v -> onBody(TextFieldValue(body.text.replaceRange(sg.start, sg.end, v.text + raw.substring(shown.length)), TextRange(sg.start + v.selection.start, sg.start + v.selection.end))) },
                                    Modifier.fillMaxWidth().defaultMinSize(minHeight = if (i == segs.lastIndex) 240.dp else 30.dp).focusRequester(segFocus[i]).onGloballyPositioned { segAt[i] = it }.onFocusChanged { if (it.isFocused) { focusedSeg = i; bodyFocused = true } else if (focusedSeg == i) { focusedSeg = -1; bodyFocused = false } }.drawBehind {
                                        val step = fontPx.sp.toPx() * sp.getInt("lineSpacing", 160) / 100f
                                        var y = step - 2
                                        if (showRules) while (y < size.height) { drawLine(ruled, Offset(0f, y), Offset(size.width, y), 1.5f); y += step }
                                    }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text, lineHeight = lineHeight, fontSize = fontPx.sp, fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else MaterialTheme.typography.bodyLarge.fontFamily), cursorBrush = SolidColor(p.accent), onTextLayout = { bodyLayout = it }, visualTransformation = live,
                    keyboardOptions = KeyboardOptions(capitalization = if (sp.getBoolean("caps", true)) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, autoCorrect = sp.getBoolean("autoCorrect", true)),
                    decorationBox = { inner -> inner() })
                                // A selection that reaches the edge of a table can carry on across it.
                                val toNext = inSeg && !local.collapsed && local.max == shown.length && i + 1 < segs.size && segs[i + 1].table
                                val toPrev = inSeg && !local.collapsed && local.min == 0 && i > 0 && segs[i - 1].table
                                if (toNext || toPrev) Text(if (toNext) "Extend the selection across the table below" else "Extend the selection across the table above",
                                    Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(p.accent.copy(alpha = .14f)).clickable {
                                        val a = sel.min; val b = sel.max
                                        tablesAsText = true
                                        setBody(body.copy(selection = if (toNext) TextRange(a, segs[i + 1].end) else TextRange(segs[i - 1].start, b)), snapshot = false)
                                    }.padding(horizontal = 12.dp, vertical = 6.dp), color = p.accent, style = MaterialTheme.typography.labelLarge)

                            }
                        }
                    }
                }
                links()
            }
            // Where a heading is: measured in the page itself, or in the preview judged by how far into the text it is.
            fun whereIs(h: Head): Float {
                if (bodyScroll.maxValue <= 0) return 0f
                val lay = bodyLayout; val pg = page?.takeIf { it.isAttached }; val at = bodyAt?.takeIf { it.isAttached }
                if (!preview && lay != null && pg != null && at != null && lay.layoutInput.text.length == body.text.length) return pg.localPositionOf(at, Offset(0f, lay.getLineTop(lay.getLineForOffset(h.at.coerceAtMost(body.text.length))))).y / bodyScroll.maxValue
                return h.at.toFloat() / body.text.length.coerceAtLeast(1) * (bodyScroll.maxValue + visible) / bodyScroll.maxValue
            }
            SideScroller({ if (bodyScroll.maxValue > 0) bodyScroll.value.toFloat() / bodyScroll.maxValue else 0f }, { if (visible <= 0) 0f else visible.toFloat() / (bodyScroll.maxValue + visible) }, { bodyScroll.isScrollInProgress }, heads, ::whereIs, { f -> away = null; insertScope.launch { bodyScroll.scrollTo((f * bodyScroll.maxValue).toInt()) } }, Modifier.fillMaxWidth())
            }
            if (bodyFocused && !preview) LinkSuggestions(body, linkTitles, onChange = { setBody(it) }, onOpen = onOpenLink)
            if (bodyFocused && !preview && sp0.getBoolean("editorBar", true)) {
                if (cursorKeys) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { EditorBar(body, selecting, { selecting = it }, { setBody(it, snapshot = false) }, { pasteHere() }, { copySelection(it) }, anchor, { anchor = it }) }
                    TextButton(onClick = { cursorKeys = false }) { Text("Format") }
                } else FormatBar(body, onChange = { setBody(it) }, onMore = { cursorKeys = true })
            }
            if (context.prefs("scribble").getBoolean("showStats", true)) Row(Modifier.fillMaxWidth().background(p.panel.copy(alpha = .7f)).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val words = wordCount + countWords(title)
                val minutes = (words / 220).coerceAtLeast(if (words > 0) 1 else 0)
                Text("%,d word%s · %,d characters · %s".format(words, if (words == 1) "" else "s", body.text.length, if (minutes >= 60) "${(minutes + 30) / 60} h" else "$minutes min read"),
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = p.secondaryText, modifier = Modifier.weight(1f))
                Text(if (failed) "Not saved yet" else if (saving || body.text != current.body || title != current.title) "Saving" else if (onComputer) "" else "Saved", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium, color = if (failed) p.danger else p.secondaryText)
                ticks?.let { (d, t) -> Text("☑ $d/$t", style = MaterialTheme.typography.labelMedium, color = p.accent) }
            }
        }
    }
    if (insertOpen) InsertDialog(onDismiss = { insertOpen = false }, onInsert = { t, _ -> insertText(t) }, onPickImage = { imagePicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
    if (find) FindReplaceDialog(body.text, onDismiss = { find = false }) { setBody(TextFieldValue(it)) }
    if (colorMenu) WonderDialog(onDismissRequest = { colorMenu = false }, title = { Text("Paper colour") }, text = {
        val p = wonderPalette()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NOTE_COLORS.forEachIndexed { i, (l, d) ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(Color(if (p.dark) d else l)).border(if (current.color == i) 3.dp else 1.dp, if (current.color == i) p.accent else p.panelBorder, CircleShape)
                    .clickable { update(current.copy(color = i)); colorMenu = false })
            }
        }
    }, confirmButton = { TextButton(onClick = { colorMenu = false }) { Text("Done") } })
    if (folderMenu) WonderDialog(onDismissRequest = { folderMenu = false }, title = { Text("Move to folder") }, text = {
        Panel {
            ListRow("No folder", icon = WonderIcons.Notes, tint = Color(0xFF7A7F87), selected = current.folder.isEmpty(), onClick = { update(current.copy(folder = "")); folderMenu = false })
            folders.forEach { f -> PanelDivider(); ListRow(f, icon = WonderIcons.Folder, tint = Color(0xFF4A90E2), selected = current.folder == f, onClick = { update(current.copy(folder = f)); folderMenu = false }) }
            PanelDivider(); ListRow("New folder…", icon = WonderIcons.CreateNewFolder, tint = Color(0xFF2E9E44), onClick = { folderMenu = false; newFolder = true })
        }
    }, confirmButton = { TextButton(onClick = { folderMenu = false }) { Text("Cancel") } })
    if (newFolder) InputDialog("New folder", "Folder name", confirm = "Create", onDismiss = { newFolder = false }) { f -> onNewFolder(f); update(current.copy(folder = f)) }
}

@Composable
private fun FindReplaceDialog(text: String, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    val count = remember(find, matchCase, text) { if (find.isEmpty()) 0 else Regex(Regex.escape(find), if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)).findAll(text).count() }
    WonderDialog(onDismissRequest = onDismiss, title = { Text("Find and replace") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(find, { find = it }, "Find", supporting = if (find.isEmpty()) null else "$count match${if (count == 1) "" else "es"}")
            Field(replace, { replace = it }, "Replace with")
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(matchCase, { matchCase = it }); Text("Match case") }
        }
    }, confirmButton = {
        TextButton(enabled = count > 0, onClick = {
            onApply(Regex(Regex.escape(find), if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)).replace(text, Regex.escapeReplacement(replace))); onDismiss()
        }) { Text("Replace all") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

/* -------------------------------------------- sketches ---------------------------------------- */

private data class Stroke2(val color: Int, val width: Float, val points: List<Offset>, val shape: Int = 0)

private fun strokesToJson(list: List<Stroke2>) = JSONArray(list.map { s ->
    JSONObject().put("c", s.color).put("w", s.width.toDouble()).put("s", s.shape).put("p", JSONArray(s.points.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) }))
}).toString()

private fun strokesFromJson(s: String): List<Stroke2> = runCatching {
    val a = JSONArray(s)
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i); val pts = o.getJSONArray("p")
        Stroke2(o.getInt("c"), o.getDouble("w").toFloat(), (0 until pts.length() / 2).map { Offset(pts.getDouble(it * 2).toFloat(), pts.getDouble(it * 2 + 1).toFloat()) }, o.optInt("s"))
    }
}.getOrDefault(emptyList())

@Composable
private fun SketchEditor(note: Note, store: NoteStore, onChangeLocal: (Note) -> Unit, onClose: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val strokes = remember(note.id) { mutableStateListOf<Stroke2>().apply { addAll(strokesFromJson(note.strokes)) } }
    val redo = remember(note.id) { mutableStateListOf<Stroke2>() }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var color by rememberSaveable { mutableIntStateOf(0xFF1B1D21.toInt()) }
    var width by rememberSaveable { mutableFloatStateOf(8f) }
    var eraser by rememberSaveable { mutableStateOf(false) }
    var tool by rememberSaveable { mutableIntStateOf(0) }
    var paperKind by remember(note.id) { mutableIntStateOf(note.color.coerceIn(0, 2)) }
    var title by remember(note.id) { mutableStateOf(note.title) }
    var canvasSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(1, 1)) }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun render(): Bitmap {
        val bmp = Bitmap.createBitmap(canvasSize.width.coerceAtLeast(1), canvasSize.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp); c.drawColor(android.graphics.Color.WHITE)
        val rule = android.graphics.Paint().apply { this.color = 0x22000000; strokeWidth = 2f }
        if (paperKind == 1) { var y = 64f; while (y < bmp.height) { c.drawLine(0f, y, bmp.width.toFloat(), y, rule); y += 64f } }
        if (paperKind == 2) { var g = 48f; while (g < maxOf(bmp.width, bmp.height)) { c.drawLine(g, 0f, g, bmp.height.toFloat(), rule); c.drawLine(0f, g, bmp.width.toFloat(), g, rule); g += 48f } }
        strokes.forEach { s ->
            val paint = android.graphics.Paint().apply { this.color = s.color; strokeWidth = s.width; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; isAntiAlias = true }
            val a = s.points.first(); val b = s.points.last()
            when (s.shape) {
                1 -> c.drawLine(a.x, a.y, b.x, b.y, paint)
                2 -> c.drawRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y), paint)
                3 -> c.drawOval(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y), paint)
                else -> { val path = android.graphics.Path(); s.points.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                    if (s.points.size == 1) c.drawPoint(a.x, a.y, paint) else c.drawPath(path, paint) }
            }
        }
        return bmp
    }
    fun persist() {
        val n = note.copy(title = title, strokes = strokesToJson(strokes), color = paperKind, updated = System.currentTimeMillis())
        val bmp = render()
        onChangeLocal(n)
        scope.launch(Dispatchers.IO) { store.sketchFile(n).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; store.commitSketch(n) }
    }
    SceneMoodEffect(SceneMood(energy = .6f, glyphs = listOf("✏", "~", "•", "◌")))
    WonderApp(
        appName = "Scribble", about = ABOUT, title = "", onBack = { persist(); onClose() },
        actions = {
            ToolbarButton(WonderIcons.Undo, "Undo", { if (strokes.isNotEmpty()) redo.add(strokes.removeAt(strokes.lastIndex)) }, enabled = strokes.isNotEmpty())
            ToolbarButton(WonderIcons.Redo, "Redo", { if (redo.isNotEmpty()) strokes.add(redo.removeAt(redo.lastIndex)) }, enabled = redo.isNotEmpty())
            ToolbarButton(WonderIcons.Share, "Share", {
                persist()
                val f = File(context.cacheDir, "share").apply { mkdirs() }.let { File(it, "${title.ifBlank { "Sketch" }.replace(Regex("[^A-Za-z0-9 _-]"), "_")}.png") }
                f.outputStream().use { render().compress(Bitmap.CompressFormat.PNG, 100, it) }
                context.share(FileProvider.getUriForFile(context, "${context.packageName}.files", f), "image/png") {}
            })
        },
        menu = listOf(
            WonderMenuItem("Clear sketch", WonderIcons.DeleteSweep) { confirmClear = true },
            WonderMenuItem("Move to trash", WonderIcons.Delete, danger = true) { persist(); onDelete() },
        )
    ) {
        val p = wonderPalette()
        Column(Modifier.fillMaxSize()) {
            BasicTextField(title, { title = it.take(120) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                textStyle = MaterialTheme.typography.titleLarge.copy(color = p.text, fontWeight = FontWeight.SemiBold), cursorBrush = SolidColor(p.accent),
                decorationBox = { inner -> if (title.isEmpty()) Text("Untitled sketch", style = MaterialTheme.typography.titleLarge, color = p.secondaryText.copy(alpha = .6f)); inner() })
            val shape = RoundedCornerShape(p.panelRadius)
            Canvas(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp).clip(shape).background(Color.White).border(1.dp, p.panelBorder, shape)
                .onSizeChanged { canvasSize = it }
                .pointerInput(eraser, color, width, tool) {
                    detectDragGestures(
                        onDragStart = { live = listOf(it) },
                        onDrag = { change, _ -> live = live + change.position },
                        onDragEnd = { strokes.add(Stroke2(if (eraser) android.graphics.Color.WHITE else color, if (eraser) width * 3 else width, live, if (eraser) 0 else tool)); redo.clear(); live = emptyList() },
                        onDragCancel = { live = emptyList() })
                }
                .pointerInput(eraser, color, width) {
                    detectTapGestures(onTap = { strokes.add(Stroke2(if (eraser) android.graphics.Color.WHITE else color, if (eraser) width * 3 else width, listOf(it))); redo.clear() })
                }
            ) {
                val ruleC = Color(0x22000000)
                if (paperKind == 1) { var y = 64f; while (y < size.height) { drawLine(ruleC, Offset(0f, y), Offset(size.width, y), 2f); y += 64f } }
                if (paperKind == 2) { var g = 48f; while (g < maxOf(size.width, size.height)) { drawLine(ruleC, Offset(g, 0f), Offset(g, size.height), 2f); drawLine(ruleC, Offset(0f, g), Offset(size.width, g), 2f); g += 48f } }
                fun draw(s: Stroke2) {
                    val st = Stroke(s.width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val a = s.points.first(); val b = s.points.last()
                    val tl = Offset(minOf(a.x, b.x), minOf(a.y, b.y)); val sz = androidx.compose.ui.geometry.Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y))
                    when {
                        s.shape == 1 -> drawLine(Color(s.color), a, b, s.width, StrokeCap.Round)
                        s.shape == 2 -> drawRect(Color(s.color), tl, sz, style = st)
                        s.shape == 3 -> drawOval(Color(s.color), tl, sz, style = st)
                        s.points.size == 1 -> drawCircle(Color(s.color), s.width / 2, a)
                        else -> { val path = Path(); s.points.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }; drawPath(path, Color(s.color), style = st) }
                    }
                }
                strokes.forEach { draw(it) }
                if (live.isNotEmpty()) draw(Stroke2(if (eraser) android.graphics.Color.WHITE else color, if (eraser) width * 3 else width, live, if (eraser) 0 else tool))
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Segmented(listOf("Pen", "Line", "Box", "Oval"), tool, Modifier.weight(1f)) { tool = it; eraser = false }
                Segmented(listOf("Plain", "Lined", "Grid"), paperKind, Modifier.weight(.8f)) { paperKind = it }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0xFF1B1D21, 0xFFE5483C, 0xFFF39C12, 0xFF2E9E44, 0xFF1E7FE8, 0xFF8E44AD).forEach { c ->
                    val on = !eraser && color == c.toInt()
                    Box(Modifier.size(if (on) 34.dp else 28.dp).clip(CircleShape).background(Color(c)).border(if (on) 3.dp else 1.dp, if (on) p.accent else p.panelBorder, CircleShape)
                        .clickable { color = c.toInt(); eraser = false })
                }
                Spacer(Modifier.weight(1f))
                listOf(4f, 8f, 16f).forEach { w ->
                    Box(Modifier.size(34.dp).clip(CircleShape).background(if (width == w) p.accent.copy(alpha = .18f) else Color.Transparent).clickable { width = w }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size((w / 1.2f + 3).dp).clip(CircleShape).background(p.text))
                    }
                }
                Box(Modifier.size(38.dp).clip(CircleShape).background(if (eraser) p.accent else p.window).border(1.dp, p.panelBorder, CircleShape).clickable { eraser = !eraser }, contentAlignment = Alignment.Center) {
                    Icon(WonderIcons.Backspace, "Eraser", tint = if (eraser) p.onAccent else p.text, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
    if (confirmClear) ConfirmDialog("Clear sketch?", "This removes every stroke. You can't undo it after leaving.", "Clear", onConfirm = { redo.clear(); redo.addAll(strokes.reversed()); strokes.clear() }, onDismiss = { confirmClear = false }, danger = true)
}

/* -------------------------------------------- markdown preview -------------------------------------------- */

@Composable
private fun MarkdownView(text: String, onToggle: (Int) -> Unit, onLink: (String) -> Unit, onReplace: (String) -> Unit = {}) {
    val p = wonderPalette()
    val lines = text.lines()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var i = 0
        var inCode = false
        while (i < lines.size) {
            val raw = lines[i]; val idx = i
            if (raw.trim().startsWith("```")) { inCode = !inCode; i++; continue }
            if (inCode) { Text(raw, Modifier.fillMaxWidth().background(p.window).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)); i++; continue }
            val l = raw.trimStart()
            // A Markdown table: consecutive lines starting with |.
            val nextIsRule = i + 1 < lines.size && lines[i + 1].contains('|') && lines[i + 1].trim().trim('|').split("|").all { it.trim().matches(Regex(":?-{2,}:?")) }
            if (l.startsWith("|") || (l.contains('|') && nextIsRule)) {
                var end = i; while (end < lines.size && lines[end].isNotBlank() && lines[end].contains('|') && (end == i || lines[end].trimStart().startsWith("|") || l.startsWith("|").not())) end++
                MarkdownTable(lines.subList(i, end), p, onLink) { sorted -> onReplace((lines.subList(0, idx) + sorted + lines.subList(end, lines.size)).joinToString("\n")) }
                i = end; continue
            }
            val img = Regex("^!\\[(.*?)\\]\\(img:(.+?)\\)$").find(l)
            when {
                img != null -> NoteImage(img.groupValues[2], img.groupValues[1])
                l.startsWith("# ") -> Text(inline(l.drop(2), p), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 8.dp))
                l.startsWith("## ") -> Text(inline(l.drop(3), p), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 6.dp))
                l.startsWith("### ") -> Text(inline(l.drop(4), p), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                l.startsWith("#### ") || l.startsWith("##### ") -> Text(inline(l.substringAfter(' '), p), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                isTodo(l) -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(isDone(l), { onToggle(idx) })
                    val body = l.removePrefix("- [ ] ").removePrefix("- [x] ").removePrefix("- [X] ").removePrefix("☐ ").removePrefix("☑ ")
                    LinkText(body, p, onLink, if (isDone(l)) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                }
                l.startsWith("- ") || l.startsWith("* ") || l.startsWith("• ") -> Row(Modifier.padding(start = ((raw.length - l.length) / 2 * 12).dp)) { Text("•  ", color = p.accent); LinkText(l.drop(2), p, onLink) }
                Regex("^\\d+\\. ").containsMatchIn(l) -> Row { Text(l.substringBefore(' ') + " ", color = p.accent); LinkText(l.substringAfter(' '), p, onLink) }
                l.startsWith("> ") -> Row(Modifier.height(IntrinsicSize.Min)) { Box(Modifier.width(3.dp).fillMaxHeight().background(p.accent)); Spacer(Modifier.width(10.dp)); LinkText(l.drop(2), p, onLink) }
                l == "---" || l == "***" -> HorizontalDivider(Modifier.padding(vertical = 8.dp), color = p.separator)
                l.isBlank() -> Spacer(Modifier.height(6.dp))
                else -> LinkText(l, p, onLink)
            }
            i++
        }
    }
}

/** Splits a table row into its cells. */
private fun cells(row: String) = row.trim().removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
    .split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|").replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n") }

/** A Markdown table drawn as a real grid. Tap a column heading to sort by it (again to reverse); the note is updated too. */
@Composable
private fun MarkdownTable(rows: List<String>, p: WonderPalette, onLink: (String) -> Unit, onSorted: (List<String>) -> Unit) {
    val header = cells(rows.first())
    val hasRule = rows.size > 1 && cells(rows[1]).all { it.matches(Regex(":?-{2,}:?")) }
    val body = rows.drop(if (hasRule) 2 else 1)
    var sortCol by remember(rows) { mutableIntStateOf(-1) }
    var asc by remember(rows) { mutableStateOf(true) }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(p.panelRadius)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(shape).border(1.dp, p.panelBorder, shape).scrollRow()) {
        val cols = maxOf(header.size, body.maxOfOrNull { cells(it).size } ?: 0)
        Row(Modifier.background(p.accent.copy(alpha = .12f))) {
            (0 until cols).forEach { c ->
                Row(Modifier.width(140.dp).clickable {
                    val nextAsc = if (sortCol == c) !asc else true
                    fun key(r: String) = cells(r).getOrElse(c) { "" }
                    val num = body.all { key(it).replace(",", "").toDoubleOrNull() != null || key(it).isBlank() }
                    val sorted = if (num) body.sortedBy { key(it).replace(",", "").toDoubleOrNull() ?: Double.MAX_VALUE } else body.sortedBy { key(it).lowercase() }
                    sortCol = c; asc = nextAsc
                    onSorted(rows.take(if (hasRule) 2 else 1) + if (nextAsc) sorted else sorted.reversed())
                }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(header.getOrElse(c) { "" }, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                    if (sortCol == c) Icon(if (asc) WonderIcons.ArrowUpward else WonderIcons.ArrowDownward, null, Modifier.size(14.dp), tint = p.accent)
                }
            }
        }
        body.forEachIndexed { r, row ->
            Row(Modifier.background(if (r % 2 == 1) p.window.copy(alpha = .6f) else Color.Transparent)) {
                val cs = cells(row)
                (0 until cols).forEach { c -> Box(Modifier.width(140.dp).padding(10.dp)) { LinkText(cs.getOrElse(c) { "" }, p, onLink) } }
            }
        }
    }
}

@Composable
private fun LinkText(s: String, p: WonderPalette, onLink: (String) -> Unit, deco: androidx.compose.ui.text.style.TextDecoration? = null) {
    val ann = inline(s, p)
    androidx.compose.foundation.text.ClickableText(ann, style = MaterialTheme.typography.bodyLarge.copy(color = p.text, textDecoration = deco)) { off ->
        ann.getStringAnnotations("link", off, off).firstOrNull()?.let { onLink(it.item) }
    }
}

/** **bold**, *italic*, `code`, [[wiki links]] and ==highlights==. */
private fun inline(s: String, p: WonderPalette): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val re = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|`(.+?)`|\\[\\[([^\\]]+)]]|==(.+?)==")
    var last = 0
    re.findAll(s).forEach { m ->
        append(s.substring(last, m.range.first))
        val (b, i, c, link, hl) = m.destructured
        when {
            b.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(b, p)) }
            i.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(inline(i, p)) }
            c.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, background = p.window)) { append(c) }
            link.isNotEmpty() -> { val target = link.substringBefore('|').substringBefore('#').trim(); pushStringAnnotation("link", target)
                withStyle(androidx.compose.ui.text.SpanStyle(color = p.accent, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)) { append(link.substringAfter('|')) }; pop() }
            hl.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(background = Color(0x66FFE135))) { append(hl) }
        }
        last = m.range.last + 1
    }
    append(s.substring(last))
}

private fun otherIcon(f: String) = when (f.substringAfterLast('.', "").lowercase()) {
    "png", "jpg", "jpeg", "webp", "gif", "svg", "bmp" -> WonderIcons.Image
    "pdf" -> WonderIcons.PictureAsPdf
    in Documents.CODE, "json", "xml", "yaml", "yml" -> WonderIcons.Code
    else -> WonderIcons.InsertDriveFile
}

/** Every text document on the phone, searchable, opened in place. */
@Composable
private fun DeviceDocuments(query: String, needAccess: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val p = wonderPalette()
    val resumed = rememberIsResumed()
    var docs by remember { mutableStateOf<List<Documents.Doc>?>(null) }
    val access = remember(resumed) { Documents.canEditAll() }
    var foldersChecked by remember { mutableIntStateOf(0) }
    var docsFound by remember { mutableIntStateOf(0) }
    var nowIn by remember { mutableStateOf("") }
    val scanStarted = remember { System.currentTimeMillis() }
    LaunchedEffect(access, resumed) { if (access && resumed) docs = withContext(Dispatchers.IO) { Documents.list(context) { f, n, d -> nowIn = f; foldersChecked = n; docsFound = d } } }
    if (!access) { EmptyState("See every document on your phone", "Turn on all files access to browse and edit text and Markdown files anywhere on your phone, right where they are.",
        icon = WonderIcons.Description, action = { WButton("Turn on all files access", needAccess, icon = WonderIcons.Storage, kind = ButtonKind.Primary) }); return }
    val list = docs
    if (list == null) { LoadingPane("Finding documents on this phone", detail = if (foldersChecked == 0) "Starting to look through your folders" else "Checked $foldersChecked folders · $docsFound documents found so far" + if (nowIn.isNotEmpty()) " · now in $nowIn" else "", startedAt = scanStarted); return }
    val shown = remember(list, query) { if (query.isBlank()) list else list.filter { it.name.contains(query, true) || it.folder.contains(query, true) } }
    if (shown.isEmpty()) { EmptyState(if (query.isBlank()) "No text documents found" else "No matches", if (query.isBlank()) "Text and Markdown files you save or download will show up here." else "No document name contains “$query”.", icon = WonderIcons.Description); return }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), state = rememberTabTopList(), contentPadding = PaddingValues(16.dp)) {
        item { Text("${shown.size} document${if (shown.size == 1) "" else "s"}", Modifier.padding(6.dp, 0.dp, 6.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = p.secondaryText) }
        items(shown.size, key = { shown[it].path }) { i ->
            val d = shown[i]
            ListRow(d.name, Modifier.panelItem(i, shown.size), subtitle = "${d.folder} · ${formatBytes(d.size)} · ${relativeTime(d.modified)}",
                icon = if (d.name.endsWith(".md") || d.name.endsWith(".markdown")) WonderIcons.Article else WonderIcons.TextSnippet,
                tint = if (d.name.endsWith(".md") || d.name.endsWith(".markdown")) Color(0xFF8E44AD) else Color(0xFF7A7F87), onClick = { onOpen(d.path) })
        }
    }
}


/** Ready-made note layouts. */
private val TEMPLATES = listOf(
    Triple("Journal", WonderIcons.Bedtime, "## How today went\n\n## Grateful for\n- \n\n## Tomorrow\n- [ ] \n"),
    Triple("Meeting", WonderIcons.Event, "**Who:** \n**When:** \n\n## Agenda\n- \n\n## Notes\n\n## Actions\n- [ ] \n"),
    Triple("Checklist", WonderIcons.CheckCircle, "- [ ] \n- [ ] \n- [ ] \n"),
    Triple("Recipe", WonderIcons.Notes, "## Ingredients\n- \n\n## Steps\n1. \n\n**Serves:** \n**Time:** \n"),
    Triple("Project", WonderIcons.Work, "## Goal\n\n## Tasks\n| Task | Who | Due |\n| --- | --- | --- |\n|  |  |  |\n\n## Notes\n"),
    Triple("Reading notes", WonderIcons.MenuBook, "**Book:** \n**Author:** \n\n## Key ideas\n- \n\n## Quotes\n> \n"),
)

@Composable
private fun NoteImage(name: String, alt: String) {
    val context = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, name) { value = withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(NoteImages.file(context, name).path)?.asImageBitmap() }.getOrNull() } }
    val b = bmp
    if (b != null) androidx.compose.foundation.Image(b, alt, Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
    else Text("[picture: $alt]", color = wonderPalette().secondaryText)
}

