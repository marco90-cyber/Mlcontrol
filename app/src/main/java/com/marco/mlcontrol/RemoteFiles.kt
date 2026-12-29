package com.marco.mlcontrol

import android.graphics.Bitmap
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.marco.mltheme.MLSettingsScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Date

private fun iconOf(f: RemoteFile): ImageVector = when {
    f.dir -> when (f.name) {
        "DCIM", "Pictures" -> Icons.Outlined.PhotoLibrary
        "Download" -> Icons.Outlined.Download
        "Music", "Audiobooks", "Podcasts", "Ringtones" -> Icons.Outlined.LibraryMusic
        "Movies" -> Icons.Outlined.VideoLibrary
        "Documents" -> Icons.Outlined.FolderCopy
        "Recordings" -> Icons.Outlined.Mic
        "Alarms" -> Icons.Outlined.Alarm
        "Notifications" -> Icons.Outlined.Notifications
        "Android" -> Icons.Outlined.Android
        else -> Icons.Outlined.Folder
    }
    f.image -> Icons.Outlined.Image
    f.ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp") -> Icons.Outlined.Movie
    f.ext in setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac") -> Icons.Outlined.MusicNote
    f.ext == "pdf" -> Icons.Outlined.PictureAsPdf
    f.ext in setOf("apk", "xapk") -> Icons.Outlined.Android
    f.ext in setOf("zip", "rar", "7z") -> Icons.Outlined.FolderZip
    f.ext in setOf("txt", "doc", "docx", "odt", "md", "xls", "xlsx", "ppt", "pptx") -> Icons.Outlined.Description
    else -> Icons.Outlined.InsertDriveFile
}

private enum class Order(val label: String) { Name("Nome"), Date("Più recenti"), Size("Più grandi") }

/** Il gestore file del telefono controllato. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteFiles(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var path by rememberSaveable { mutableStateOf("") }
    // cartelle già viste: tornando indietro compaiono subito, poi si aggiornano
    val seen = remember { mutableStateMapOf<String, RemoteFolder>() }
    val positions = remember { mutableMapOf<String, LazyListState>() }
    var error by remember { mutableStateOf("") }
    var pulled by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var order by rememberSaveable { mutableStateOf(Order.Name) }
    var search by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(listOf<RemoteFile>()) }
    var moving by remember { mutableStateOf(listOf<RemoteFile>()) }
    var actions by remember { mutableStateOf<RemoteFile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<RemoteFile?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(listOf<RemoteFile>()) }
    var viewing by remember { mutableStateOf<RemoteFile?>(null) }
    var space by remember { mutableStateOf<JSONArray?>(null) }
    var work by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun tell(text: String) { scope.launch { snack.showSnackbar(text) } }

    /** Un lavoro alla volta, con la barra in basso; alla fine l'elenco si rilegge. */
    fun run(label: String, block: suspend () -> Unit) {
        if (work != null) return tell("Aspetta la fine dell'operazione in corso")
        work = label
        part = null
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell(e.message ?: "Non riuscito")
            } finally {
                work = null
                tick++
            }
        }
    }

    /** Ripete [action] su ogni elemento e dice quanti non sono riusciti. */
    fun each(label: String, items: List<RemoteFile>, action: (RemoteFile) -> Unit) = run(label) {
        var problem = ""
        var failed = 0
        items.forEachIndexed { i, f ->
            currentCoroutineContext().ensureActive()
            part = i.toFloat() / items.size
            runCatching { action(f) }.onFailure { failed++; problem = it.message.orEmpty() }
        }
        if (failed > 0) throw IllegalStateException(
            if (items.size == 1) problem.ifEmpty { "Non riuscito" } else "$failed su ${items.size} non riusciti: $problem"
        )
    }

    fun upload(find: () -> List<Upload>) {
        val dir = path
        run("Preparo i file…") {
            val list = find()
            val total = list.sumOf { it.size.coerceAtLeast(0) }.coerceAtLeast(1)
            var done = 0L
            list.forEachIndexed { i, item ->
                work = "Carico ${i + 1} di ${list.size}"
                FileApi.upload(ctx, item, dir) { done += it; part = done.toFloat() / total }
            }
            tell(if (list.size == 1) "File caricato" else "${list.size} file caricati")
        }
    }

    fun download(items: List<RemoteFile>) {
        val ok = runCatching { items.forEach { FileApi.download(ctx, it) } }.isSuccess
        tell(if (!ok) "Download non riuscito" else if (items.size == 1) "Scarico ${items[0].name} in Download" else "Scarico ${items.size} elementi in Download")
    }

    fun go(to: String) {
        path = to
        search = null
        selected = emptyList()
        error = ""
    }

    fun open(f: RemoteFile) {
        if (f.dir) go(f.path)
        else if (f.image) viewing = f
        else run("Apro ${f.name}") {
            var done = 0L
            val copy = FileApi.fetch(ctx, f) { done += it; part = done.toFloat() / f.size.coerceAtLeast(1) }
            withContext(Dispatchers.Main) { openWith(ctx, copy) }
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { list ->
        if (list.isNotEmpty()) upload { list.map { pickedFile(ctx, it) } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) upload { pickedFolder(ctx, tree) }
    }

    LaunchedEffect(path, tick) {
        val dir = path
        runCatching { withContext(Dispatchers.IO) { FileApi.list(ctx, dir) } }
            .onSuccess { folder ->
                seen[dir] = folder
                error = ""
                selected = selected.mapNotNull { old -> folder.entries.firstOrNull { it.path == old.path } }
            }
            .onFailure {
                if (it is CancellationException) throw it
                error = it.message ?: "Telefono non raggiungibile"
            }
        pulled = false
    }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptyList()
            search != null -> search = null
            path.isNotEmpty() -> go(path.substringBeforeLast('/', ""))
            else -> back()
        }
    }

    space?.let { sections ->
        BackHandler { space = null }
        MLSettingsScaffold("Spazio", onBack = { space = null }) { InfoGroups(sections) }
        return
    }

    val folder = seen[path]
    val shown = remember(folder, order, search) {
        folder?.entries.orEmpty().filter { it.name.contains(search.orEmpty(), ignoreCase = true) }.let { list ->
            when (order) {
                Order.Name -> list // il server le manda già in ordine di nome
                Order.Date -> list.sortedWith(compareBy({ !it.dir }, { -it.modified }))
                Order.Size -> list.sortedWith(compareBy({ !it.dir }, { -it.size }))
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            if (selected.isNotEmpty()) TopAppBar(
                title = { Text("${selected.size}") },
                navigationIcon = { IconButton({ selected = emptyList() }) { Icon(Icons.Outlined.Close, "Annulla selezione") } },
                actions = {
                    IconButton({ selected = shown }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
                    IconButton({ download(selected); selected = emptyList() }) { Icon(Icons.Outlined.Download, "Scarica") }
                    IconButton({ moving = selected; selected = emptyList() }) { Icon(Icons.Outlined.DriveFileMove, "Sposta") }
                    IconButton({ deleting = selected }) { Icon(Icons.Outlined.Delete, "Elimina") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) else TopAppBar(
                title = {
                    val s = search
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(s != null) { if (s != null) focus.requestFocus() }
                    if (s == null) Text(
                        path.substringAfterLast('/').ifEmpty { "File" }, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    ) else TextField(
                        s, { search = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text("Cerca in questa cartella") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                },
                navigationIcon = {
                    IconButton({
                        if (search != null) search = null
                        else if (path.isNotEmpty()) go(path.substringBeforeLast('/', ""))
                        else back()
                    }) { Icon(Icons.Outlined.ArrowBack, "Indietro") }
                },
                actions = {
                    IconButton({ search = if (search == null) "" else null }) {
                        Icon(if (search == null) Icons.Outlined.Search else Icons.Outlined.Close, "Cerca")
                    }
                    var sorting by remember { mutableStateOf(false) }
                    IconButton({ sorting = true }) { Icon(Icons.Outlined.Sort, "Ordina") }
                    DropdownMenu(sorting, { sorting = false }) {
                        Order.entries.forEach { o ->
                            DropdownMenuItem(
                                { Text(o.label) }, { order = o; sorting = false },
                                trailingIcon = { if (o == order) Icon(Icons.Outlined.Check, null) }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (selected.isEmpty() && moving.isEmpty() && work == null && folder != null) {
                FloatingActionButton({ adding = true }) { Icon(Icons.Outlined.Add, "Aggiungi") }
            }
        },
        bottomBar = {
            Column {
                work?.let { label ->
                    BottomCard {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val value = part
                            if (value == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else LinearProgressIndicator({ value.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        }
                        TextButton({ job?.cancel() }) { Text("Ferma") }
                    }
                }
                if (moving.isNotEmpty()) BottomCard {
                    Text(
                        if (moving.size == 1) moving[0].name else "${moving.size} elementi", Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    TextButton({ moving = emptyList() }) { Text("Annulla") }
                    Button({
                        val items = moving
                        val dir = path
                        moving = emptyList()
                        each("Sposto…", items) { FileApi.move(ctx, it.path, childPath(dir, it.name)) }
                    }) { Text("Sposta qui") }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (path.isNotEmpty()) Crumbs(path) { go(it) }
            PullToRefreshBox(pulled, { pulled = true; tick++ }, Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxSize(), positions.getOrPut(path) { LazyListState() },
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (path.isEmpty() && folder != null && search == null) item("space") {
                        FreeSpace(Formatter.formatShortFileSize(ctx, folder.free)) {
                            run("Analizzo lo spazio…") { space = JSONArray(call(ctx, "/api/files/space")) }
                        }
                    }
                    if (error.isNotEmpty()) item("error") {
                        Empty(Icons.Outlined.CloudOff, error)
                    } else if (folder == null) item("loading") {
                        Box(Modifier.fillMaxWidth().padding(64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else if (shown.isEmpty()) item("empty") {
                        Empty(Icons.Outlined.FolderOpen, if (search.isNullOrEmpty()) "Cartella vuota" else "Nessun risultato")
                    }
                    items(shown, { "f:" + it.path }) { f ->
                        val chosen = selected.any { it.path == f.path }
                        fun toggle() { selected = if (chosen) selected.filter { it.path != f.path } else selected + f }
                        FileRow(
                            f, chosen, selected.isNotEmpty(),
                            onClick = { if (selected.isNotEmpty()) toggle() else open(f) },
                            onLong = { toggle() }, onMore = { actions = f }
                        )
                    }
                }
            }
        }
    }

    actions?.let { f ->
        ModalBottomSheet({ actions = null }) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(iconOf(f), null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail(f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            fun close(then: () -> Unit) { actions = null; then() }
            SheetRow("Apri", if (f.dir) Icons.Outlined.FolderOpen else Icons.Outlined.OpenInNew) { close { open(f) } }
            SheetRow(if (f.dir) "Scarica in zip" else "Scarica", Icons.Outlined.Download) { close { download(listOf(f)) } }
            SheetRow("Rinomina", Icons.Outlined.Edit) { close { naming = f } }
            SheetRow("Sposta", Icons.Outlined.DriveFileMove) { close { moving = listOf(f) } }
            SheetRow("Elimina", Icons.Outlined.Delete, MaterialTheme.colorScheme.error) { close { deleting = listOf(f) } }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (adding) ModalBottomSheet({ adding = false }) {
        SheetRow("Carica file", Icons.Outlined.UploadFile) { adding = false; pickFiles.launch("*/*") }
        SheetRow("Carica cartella", Icons.Outlined.DriveFolderUpload) { adding = false; pickFolder.launch(null) }
        SheetRow("Nuova cartella", Icons.Outlined.CreateNewFolder) { adding = false; creating = true }
        Spacer(Modifier.height(16.dp))
    }

    if (creating) NameDialog("Nuova cartella", "", "Crea", { creating = false }) { name ->
        creating = false
        val target = childPath(path, name)
        run("Creo la cartella…") { FileApi.mkdir(ctx, target) }
    }
    naming?.let { f ->
        NameDialog("Rinomina", f.name, "Rinomina", { naming = null }) { name ->
            naming = null
            if (name != f.name) run("Rinomino…") { FileApi.move(ctx, f.path, childPath(f.path.substringBeforeLast('/', ""), name)) }
        }
    }
    if (deleting.isNotEmpty()) AlertDialog(
        onDismissRequest = { deleting = emptyList() },
        icon = { Icon(Icons.Outlined.Delete, null) },
        title = { Text(if (deleting.size == 1) "Eliminare ${deleting[0].name}?" else "Eliminare ${deleting.size} elementi?") },
        text = {
            Text(
                (if (deleting.any { it.dir }) "Si elimina anche tutto quello che c'è dentro le cartelle. " else "") +
                    "Non si può annullare."
            )
        },
        confirmButton = {
            TextButton(
                {
                    val items = deleting
                    deleting = emptyList()
                    selected = emptyList()
                    each("Elimino…", items) { FileApi.delete(ctx, it.path) }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("Elimina") }
        },
        dismissButton = { TextButton({ deleting = emptyList() }) { Text("Annulla") } }
    )
    viewing?.let { f -> Viewer(f, shown.filter { it.image }, { viewing = it }, { download(listOf(it)) }) { viewing = null } }
}

@Composable
private fun detail(f: RemoteFile): String {
    val ctx = LocalContext.current
    return remember(f) {
        val date = DateFormat.getMediumDateFormat(ctx).format(Date(f.modified))
        if (f.dir) date else Formatter.formatShortFileSize(ctx, f.size) + " · " + date
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(f: RemoteFile, chosen: Boolean, choosing: Boolean, onClick: () -> Unit, onLong: () -> Unit, onMore: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(if (chosen) colors.secondaryContainer else Color.Transparent)
            .combinedClickable(onLongClick = onLong, onClick = onClick)
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(
                if (chosen) colors.primary else if (f.dir) colors.primaryContainer else colors.surfaceContainerHighest
            ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (chosen) Icons.Outlined.Check else iconOf(f), null,
                tint = if (chosen) colors.onPrimary else if (f.dir) colors.onPrimaryContainer else colors.onSurfaceVariant
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(f.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail(f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (choosing) Spacer(Modifier.size(48.dp))
        else IconButton(onMore) { Icon(Icons.Outlined.MoreVert, "Azioni per ${f.name}", tint = colors.onSurfaceVariant) }
    }
}

/** Il percorso, toccabile, sempre fermo sull'ultima cartella. */
@Composable
private fun Crumbs(path: String, go: (String) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val parts = path.split('/')
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ go("") }) { Text("Memoria") }
        parts.forEachIndexed { i, name ->
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ go(parts.take(i + 1).joinToString("/")) }, enabled = i < parts.lastIndex) { Text(name) }
        }
    }
}

@Composable
private fun FreeSpace(free: String, analyze: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(4.dp, 4.dp, 4.dp, 12.dp), RoundedCornerShape(28.dp), colors.primaryContainer, colors.onPrimaryContainer) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(free, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("liberi sul telefono", style = MaterialTheme.typography.bodyMedium)
            }
            Button(analyze) { Text("Analizza") }
        }
    }
}

@Composable
private fun Empty(icon: ImageVector, text: String) {
    Column(
        Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BottomCard(content: @Composable RowScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically, content = content
        )
    }
}

@Composable
private fun SheetRow(label: String, icon: ImageVector, color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color)
        Text(label, Modifier.padding(start = 20.dp), color = color, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun NameDialog(title: String, start: String, action: String, cancel: () -> Unit, done: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val clean = name.trim()
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true) },
        confirmButton = {
            TextButton({ done(clean) }, enabled = clean.isNotEmpty() && '/' !in clean && clean != "." && clean != "..") { Text(action) }
        },
        dismissButton = { TextButton(cancel) { Text("Annulla") } }
    )
}

/** Anteprima delle foto a tutto schermo: pizzico per ingrandire, frecce per passare alle altre. */
@Composable
private fun Viewer(file: RemoteFile, all: List<RemoteFile>, show: (RemoteFile) -> Unit, download: (RemoteFile) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Immersive()
        var image by remember(file.path) { mutableStateOf<Bitmap?>(null) }
        var problem by remember(file.path) { mutableStateOf("") }
        var zoom by remember(file.path) { mutableFloatStateOf(1f) }
        var offset by remember(file.path) { mutableStateOf(Offset.Zero) }
        LaunchedEffect(file.path) {
            runCatching { withContext(Dispatchers.IO) { FileApi.picture(ctx, file) } }
                .onSuccess { image = it }
                .onFailure {
                    if (it is CancellationException) throw it
                    problem = it.message ?: "Anteprima non disponibile"
                }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            image?.let {
                Image(
                    it.asImageBitmap(), file.name,
                    Modifier.fillMaxSize().pointerInput(file.path) {
                        detectTransformGestures { _, pan, by, _ ->
                            zoom = (zoom * by).coerceIn(1f, 6f)
                            val x = size.width * (zoom - 1) / 2
                            val y = size.height * (zoom - 1) / 2
                            offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
                        }
                    }.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y },
                    contentScale = ContentScale.Fit
                )
            }
            if (problem.isNotEmpty()) Text(problem, Modifier.padding(32.dp), color = Color.White, textAlign = TextAlign.Center)
            else if (image == null) CircularProgressIndicator()

            Text(
                file.name,
                Modifier.align(Alignment.TopCenter).padding(top = 48.dp, start = 24.dp, end = 24.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
                color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val at = all.indexOfFirst { it.path == file.path }
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (at > 0) OverlayButton(Icons.Outlined.ChevronLeft, "Precedente") { show(all[at - 1]) }
                OverlayButton(Icons.Outlined.Download, "Scarica") { download(file) }
                OverlayButton(Icons.Outlined.Close, "Chiudi") { close() }
                if (at in 0 until all.lastIndex) OverlayButton(Icons.Outlined.ChevronRight, "Successiva") { show(all[at + 1]) }
            }
        }
    }
}
