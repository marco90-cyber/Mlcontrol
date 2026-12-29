package com.marco.mlcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private class RemoteApp(o: JSONObject) {
    val id: String = o.getString("package")
    val name: String = o.getString("name")
    val system = o.getBoolean("system")
    val launch = o.getBoolean("launch")
    val bytes = o.optLong("bytes")
    val size: String = o.getString("size")
    val cache: String = o.getString("cache")
    val version: String = o.getString("version")
}

private val icons = LruCache<String, Bitmap>(300)

@Composable
private fun AppIcon(app: RemoteApp) {
    val ctx = LocalContext.current
    var icon by remember(app.id) { mutableStateOf(icons.get(app.id)) }
    LaunchedEffect(app.id) {
        if (icon != null) return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.IO) { callBytes(ctx, "/api/apps/icon?package=" + app.id).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
        }.onSuccess { if (it != null) { icons.put(app.id, it); icon = it } }.onFailure { if (it is CancellationException) throw it }
    }
    val picture = icon
    if (picture != null) Image(picture.asImageBitmap(), null, Modifier.size(48.dp))
    else Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Text(app.name.take(1).uppercase(), color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
    }
}

/** Manda un file APK al telefono controllato. */
private suspend fun install(ctx: Context, uri: Uri, step: (Float) -> Unit): String {
    val file = pickedFile(ctx, uri)
    if (file.size <= 0) error("Dimensione del file sconosciuta")
    val c = openServer(ctx, "/api/apps/install", post = true) {
        it.doOutput = true
        it.setFixedLengthStreamingMode(file.size)
    }
    try {
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            c.outputStream.use { out ->
                val buffer = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    step(done.toFloat() / file.size)
                }
            }
        }
        if (c.responseCode != 200) error(c.errorStream?.bufferedReader()?.readText() ?: "Errore ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

/** Le app del telefono controllato: aprire, installare, disinstallare e svuotare la cache. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsPage(back: () -> Unit, openScreen: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme
    var apps by remember { mutableStateOf<List<RemoteApp>?>(null) }
    var error by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var system by remember { mutableStateOf(false) }
    var bySize by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<RemoteApp?>(null) }
    var removing by remember { mutableStateOf<RemoteApp?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var pulled by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    // le conferme di Android compaiono sull'altro telefono: il messaggio porta direttamente allo schermo
    fun tell(text: String) {
        scope.launch {
            val confirm = "Schermo" in text || "conferma" in text.lowercase()
            if (snack.showSnackbar(text, if (confirm) "Apri schermo" else null, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) openScreen()
        }
    }
    fun act(app: RemoteApp, action: String) {
        chosen = null
        scope.launch {
            try {
                tell(withContext(Dispatchers.IO) { call(ctx, "/api/apps/$action?package=${app.id}", post = true) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell(e.message ?: "Non riuscito")
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) job = scope.launch {
            part = 0f
            try {
                tell(withContext(Dispatchers.IO) { install(ctx, uri) { part = it } })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell(e.message ?: "Invio non riuscito")
            } finally {
                part = null
                tick++
            }
        }
    }
    LaunchedEffect(tick) {
        runCatching {
            withContext(Dispatchers.IO) {
                val a = JSONObject(call(ctx, "/api/apps")).getJSONArray("apps")
                (0 until a.length()).map { RemoteApp(a.getJSONObject(it)) }
            }
        }.onSuccess { apps = it; error = "" }.onFailure {
            if (it is CancellationException) throw it
            error = it.message ?: "Telefono non raggiungibile"
        }
        pulled = false
    }

    val shown = remember(apps, search, system, bySize) {
        apps.orEmpty().filter { it.system == system && it.name.contains(search, true) }.let { list -> if (bySize) list.sortedByDescending { it.bytes } else list }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text("App", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(back) { Icon(Icons.Outlined.ArrowBack, "Indietro") } },
                actions = { IconButton(openScreen) { Icon(Icons.Outlined.Smartphone, "Schermo del telefono") } }
            )
        },
        floatingActionButton = {
            if (part == null) ExtendedFloatingActionButton(
                { Text("Installa APK") }, { Icon(Icons.Outlined.InstallMobile, null) }, { pick.launch("application/vnd.android.package-archive") }
            )
        },
        bottomBar = {
            part?.let { value ->
                Surface(Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(24.dp), colors.surfaceContainerHigh) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Invio dell'APK")
                            LinearProgressIndicator({ value.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        }
                        TextButton({ job?.cancel() }) { Text("Ferma") }
                    }
                }
            }
        }
    ) { padding ->
        PullToRefreshBox(pulled, { pulled = true; tick++ }, Modifier.padding(padding).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp)) {
                item("tools") {
                    Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Cerca un'app") }, singleLine = true, shape = CircleShape,
                            leadingIcon = { Icon(Icons.Outlined.Search, null) },
                            trailingIcon = { if (search.isNotEmpty()) IconButton({ search = "" }) { Icon(Icons.Outlined.Close, "Svuota") } }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!system, { system = false }, { Text("Installate") }, shape = CircleShape)
                            FilterChip(system, { system = true }, { Text("Di sistema") }, shape = CircleShape)
                            if (apps.orEmpty().any { it.bytes > 0 }) FilterChip(bySize, { bySize = !bySize }, { Text("Più grandi") }, shape = CircleShape)
                        }
                        if (apps != null) Text("${shown.size} app", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                }
                if (error.isNotEmpty()) item("error") { Text(error, Modifier.fillMaxWidth().padding(32.dp), color = colors.error, textAlign = TextAlign.Center) }
                else if (apps == null) item("wait") { Box(Modifier.fillMaxWidth().padding(64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                items(shown, { it.id }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { chosen = app }.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(app)
                        Column(Modifier.weight(1f)) {
                            Text(app.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(app.size, app.version).filter { it.isNotEmpty() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                            )
                        }
                        Icon(Icons.Outlined.MoreVert, null, tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }

    chosen?.let { app ->
        ModalBottomSheet({ chosen = null }) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app)
                Column {
                    Text(app.name, style = MaterialTheme.typography.titleLarge)
                    Text(app.id, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    val sizes = listOf(app.size, if (app.cache.isEmpty()) "" else "cache ${app.cache}").filter { it.isNotEmpty() }.joinToString(" · ")
                    if (sizes.isNotEmpty()) Text(sizes, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (app.launch) SheetRow("Apri sul telefono", Icons.Outlined.OpenInNew) { act(app, "open") }
            SheetRow("Cache, dati e arresto", Icons.Outlined.CleaningServices) { act(app, "info") }
            if (!app.system) SheetRow("Disinstalla", Icons.Outlined.Delete, colors.error) { chosen = null; removing = app }
            Spacer(Modifier.height(16.dp))
        }
    }
    removing?.let { app ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Disinstallare ${app.name}?") },
            text = { Text("Android chiederà conferma anche sull'altro telefono.") },
            confirmButton = { TextButton({ removing = null; act(app, "uninstall") }) { Text("Disinstalla", color = colors.error) } },
            dismissButton = { TextButton({ removing = null }) { Text("Annulla") } }
        )
    }
}
