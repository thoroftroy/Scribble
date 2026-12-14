package dev.wonderdesk.scribble

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.wonderdesk.shared.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** A folder on a computer that Ripple keeps a live copy of on this phone. */
data class ComputerFolder(val id: String, val fp: String, val computer: String, val name: String, val remote: String, val local: String, val status: String, val busy: Boolean, val ok: Boolean, val old: Boolean)

/** Talks to Wonderdesk Ripple, which does the copying. Everything here blocks: call it off the main thread. */
object ComputerFolders {
    private val LINK: Uri = Uri.parse("content://dev.wonderdesk.ripple.link")
    val CHANGED: Uri = Uri.parse("$LINK/folders/changed")
    val STATUS: Uri = Uri.parse("$LINK/folders/status")

    data class Computer(val fp: String, val name: String, val home: String)
    data class State(val folders: List<ComputerFolder> = emptyList(), val rippleAllowed: Boolean = true)

    fun call(c: Context, method: String, vararg args: Pair<String, String>): Bundle {
        val b = c.contentResolver.call(LINK, method, null, Bundle().apply { args.forEach { putString(it.first, it.second) } }) ?: throw RuntimeException("Update Wonderdesk Ripple on this phone first")
        b.getString("error")?.let { throw RuntimeException(if ("unknown request" in it) OLD else it) }
        return b
    }
    const val OLD = "Ripple on the computer needs an update first"

    fun installed(c: Context) = c.packageManager.getLaunchIntentForPackage("dev.wonderdesk.ripple") != null

    fun computers(c: Context): List<Computer> = runCatching {
        c.contentResolver.query(Uri.parse("$LINK/computers"), arrayOf("fp", "name", "home"), null, null, null)?.use { q -> buildList { while (q.moveToNext()) add(Computer(q.getString(0), q.getString(1), q.getString(2) ?: "")) } }
    }.getOrNull().orEmpty()

    fun state(c: Context): State = runCatching {
        val b = call(c, "folders"); val a = JSONArray(b.getString("folders"))
        State((0 until a.length()).map { i -> a.getJSONObject(i).let { ComputerFolder(it.getString("id"), it.getString("fp"), it.getString("computer"), it.getString("name"), it.getString("remote"), it.getString("local"), it.getString("status"), it.getBoolean("busy"), it.getBoolean("ok"), it.getBoolean("old")) } }, b.getBoolean("allowed", true))
    }.getOrDefault(State())

    /** Folders inside [path] on the computer, and how many files are there. */
    fun list(c: Context, fp: String, path: String): Pair<List<String>, Int> {
        val u = LINK.buildUpon().appendPath("computers").appendPath(fp).appendPath("ls").appendQueryParameter("path", path).build()
        val dirs = ArrayList<String>(); var files = 0
        (c.contentResolver.query(u, arrayOf("name", "dir", "hidden"), null, null, null) ?: throw RuntimeException("Couldn't reach the computer")).use { q ->
            while (q.moveToNext()) if (q.getInt(2) == 0) { if (q.getInt(1) == 1) dirs += q.getString(0) else files++ }
        }
        return dirs to files
    }

    fun find(c: Context, fp: String, query: String): List<String> = JSONArray(call(c, "folder_find", "fp" to fp, "query" to query).getString("dirs")).let { a -> (0 until a.length()).map { a.getString(it) } }
    fun sync(c: Context, path: String) { call(c, "folder_sync", "path" to path) }

    /** A single note Ripple shares with a computer: what to tell the person, and whether it is waiting to go out. Null for any other file. */
    data class NoteState(val text: String, val waiting: Boolean)
    fun note(c: Context, path: String): NoteState? = runCatching { call(c, "note_status", "path" to path) }.getOrNull()?.let { b -> b.getString("text")?.let { NoteState(it, b.getBoolean("waiting")) } }

    /** True for a folder Ripple keeps in step with a computer. */
    fun isSynced(path: String?) = path?.contains("/Ripple Folders/") == true
}

/** The folders kept in step with computers, always up to date. Also keeps Ripple connected while Scribble is on screen. */
@Composable
fun rememberComputerFolders(onChanged: () -> Unit): State<ComputerFolders.State> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(ComputerFolders.State()) }
    val changed by rememberUpdatedState(onChanged)
    val resumed = rememberIsResumed()
    val scope = rememberCoroutineScope()
    DisposableEffect(resumed) {
        if (!resumed || !ComputerFolders.installed(context)) return@DisposableEffect onDispose { }
        // Holding the provider open keeps Ripple's process running, so changes on the computer arrive the moment they are made.
        val client = runCatching { context.contentResolver.acquireContentProviderClient(ComputerFolders.CHANGED) }.getOrNull()
        fun load() = scope.launch { state.value = withContext(Dispatchers.IO) { ComputerFolders.state(context) } }
        val h = Handler(Looper.getMainLooper())
        val files = object : ContentObserver(h) { override fun onChange(self: Boolean) { changed() } }
        val status = object : ContentObserver(h) { override fun onChange(self: Boolean) { load() } }
        runCatching { context.contentResolver.registerContentObserver(ComputerFolders.CHANGED, false, files); context.contentResolver.registerContentObserver(ComputerFolders.STATUS, false, status) }
        load()
        onDispose { context.contentResolver.unregisterContentObserver(files); context.contentResolver.unregisterContentObserver(status); runCatching { client?.close() } }
    }
    return state
}

/** Browse a computer's folders, or type part of a name, and open one. [onOpen] gets the copy's folder on this phone. */
@Composable
fun ComputerFolderPicker(onBack: () -> Unit, onOpen: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = wonderPalette()
    var computers by remember { mutableStateOf<List<ComputerFolders.Computer>?>(null) }
    var computer by remember { mutableStateOf<ComputerFolders.Computer?>(null) }
    var path by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf<List<String>?>(null) }   // full paths
    var files by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var allowed by remember { mutableStateOf(true) }
    val resumed = rememberIsResumed()
    val home = computer?.home?.trimEnd('/').orEmpty()
    fun nameOf(f: String) = f.trimEnd('/').substringAfterLast('/')
    fun short(f: String) = if (home.isNotEmpty() && (f == home || f.startsWith("$home/"))) "~" + f.removePrefix(home) else f

    LaunchedEffect(resumed) {
        if (!resumed) return@LaunchedEffect
        withContext(Dispatchers.IO) { ComputerFolders.computers(context) to ComputerFolders.state(context).rippleAllowed }.let { (l, ok) ->
            computers = l; allowed = ok
            if (computer == null) l.firstOrNull()?.let { computer = it; path = it.home.ifBlank { "/" } }
        }
    }
    LaunchedEffect(computer, path, query, retry) {
        val comp = computer ?: return@LaunchedEffect
        dirs = null; error = null
        if (query.isNotBlank()) delay(350)
        val r = withContext(Dispatchers.IO) { runCatching {
            if (query.isNotBlank()) ComputerFolders.find(context, comp.fp, query.trim()) to 0
            else ComputerFolders.list(context, comp.fp, path).let { (d, n) -> d.map { path.trimEnd('/') + "/" + it } to n }
        } }
        r.onSuccess { dirs = it.first; files = it.second }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message ?: "Couldn't reach ${comp.name}" }
    }
    fun open(folder: String) {
        val comp = computer ?: return
        opening = folder; error = null; progress = null
        scope.launch {
            val poll = launch { while (true) { delay(500); progress = withContext(Dispatchers.IO) { ComputerFolders.state(context).folders.firstOrNull { it.busy }?.status } } }
            val r = withContext(Dispatchers.IO) { runCatching {
                val before = ComputerFolders.state(context).folders.map { it.id }
                val b = ComputerFolders.call(context, "folder_open", "fp" to comp.fp, "path" to folder)
                val local = b.getString("local")!!
                // A first copy that fails leaves nothing behind; a folder opened before still opens with what is here.
                try { ComputerFolders.sync(context, local) } catch (e: Exception) { val id = b.getString("id")!!; if (id !in before) { runCatching { ComputerFolders.call(context, "folder_stop", "id" to id) }; throw e } }
                File(local)
            } }
            poll.cancel(); opening = null
            r.onSuccess(onOpen).onFailure { error = it.message ?: "Couldn't open that folder" }
        }
    }
    val atHome = path.trimEnd('/') == home || path == "/"
    fun up() { if (query.isNotBlank()) query = "" else if (opening != null) Unit else if (atHome) onBack() else path = path.trimEnd('/').substringBeforeLast('/').ifBlank { "/" } }
    BackHandler { up() }
    WonderApp(appName = "Scribble", about = "", title = if (atHome) "Open from ${computer?.name ?: "computer"}" else nameOf(path), subtitle = if (computer == null) null else short(path), onBack = { up() }) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if ((computers?.size ?: 0) > 1) Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    computers!!.forEach { c -> Chip(c.name, c == computer, { computer = c; path = c.home.ifBlank { "/" }; query = "" }) }
                }
                if (computer != null && opening == null) SearchField(query, { query = it }, "Find a folder by name")
                if (!atHome && query.isBlank() && opening == null && error == null && allowed) {
                    WButton("Open “${nameOf(path)}”", { open(path) }, Modifier.fillMaxWidth(), icon = WonderIcons.FolderOpen, kind = ButtonKind.Primary)
                    Text("With every folder inside it. It stays in sync with ${computer?.name}.", style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                }
            }
            val list = dirs
            when {
                computers == null -> LoadingPane("Looking for your computers")
                computers!!.isEmpty() -> EmptyState("No computer connected", "Pair your computer in Wonderdesk Ripple, then its folders show here.", icon = WonderIcons.Cast, action = {
                    WButton("Open Ripple", { context.packageManager.getLaunchIntentForPackage("dev.wonderdesk.ripple")?.let { runCatching { context.startActivity(it) } } }, kind = ButtonKind.Primary) })
                !allowed -> EmptyState("One switch to turn on", "Ripple needs all files access to keep the folder on this phone.", icon = WonderIcons.Storage, action = {
                    WButton("Allow it", { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).setData(Uri.parse("package:dev.wonderdesk.ripple"))) } }, kind = ButtonKind.Primary) })
                opening != null -> LoadingPane("Opening ${nameOf(opening!!)}", detail = progress ?: "Copying it to this phone")
                error == ComputerFolders.OLD -> UpdateComputer(computer!!.fp, computer!!.name) { retry++ }
                error != null -> EmptyState("Couldn't do that", error!!, icon = WonderIcons.Error, action = { WButton("Try again", { retry++ }, kind = ButtonKind.Primary) })
                list == null -> LoadingPane(if (query.isBlank()) "Reading the folders on ${computer?.name}" else "Looking for “$query”")
                list.isEmpty() -> EmptyState(if (query.isBlank()) "No folders in here" else "No folder found", if (query.isBlank()) "$files file${if (files == 1) "" else "s"}. Tap Open above to use this folder." else "No folder name contains “$query”.", icon = WonderIcons.Folder)
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp)) {
                    itemsIndexed(list, key = { _, d -> d }) { i, d ->
                        ListRow(nameOf(d), Modifier.panelItem(i, list.size), subtitle = if (query.isNotBlank()) short(d.substringBeforeLast('/')) else null, icon = WonderIcons.Folder, tint = Color(0xFF4A90E2),
                            chevron = true, onClick = { query = ""; path = d })
                    }
                }
            }
        }
    }
}

/** Ripple on the computer is too old for folders: one button updates it from here. */
@Composable
fun UpdateComputer(fp: String, name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    if (running) LoadingPane("Updating Ripple on $name", detail = "About a minute. This carries on by itself")
    else EmptyState("Update Ripple on $name", failed ?: "The Ripple on your computer is too old to share whole folders. You can update it from here.", icon = WonderIcons.Refresh,
        action = { WButton("Update it now", { ask = true }, icon = WonderIcons.Download, kind = ButtonKind.Primary) })
    if (ask) ConfirmDialog("Update and restart Ripple?", "Programs running in Ripple terminals on $name, such as Claude or opencode, will stop. The terminals open again by themselves afterwards.", "Update", {
        running = true; failed = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                ComputerFolders.call(context, "folder_update_computer", "fp" to fp)
                // Ready once it answers a request only the new version knows.
                val until = System.currentTimeMillis() + 180_000
                while (true) {
                    Thread.sleep(4000)
                    if (runCatching { ComputerFolders.find(context, fp, "zz-ready") }.isSuccess) break
                    if (System.currentTimeMillis() > until) throw RuntimeException("It hasn't finished after 3 minutes. Check the computer is on, then try again")
                }
            } }
            running = false
            r.onSuccess { onDone() }.onFailure { failed = it.message }
        }
    }, { ask = false })
}
