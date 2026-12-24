package com.marco.mlcontrol

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun picture(bytes: ByteArray): Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Immagine non valida")

@Composable
private fun Note(text: String) {
    if (text.isNotEmpty()) Text(text, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
}

/** Manda un comando e riporta la risposta del telefono. */
@Composable
private fun rememberSend(note: (String) -> Unit): (String) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return { path ->
        scope.launch {
            note(runCatching { withContext(Dispatchers.IO) { call(ctx, path, post = true) } }
                .fold({ if (it == "ok") "" else it }, { it.message ?: "Non riuscito" }))
        }
    }
}

@Composable
fun GuardPage() {
    val ctx = LocalContext.current
    var note by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var selected by remember { mutableStateOf(0L) }
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(tick) {
        while (true) {
            runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/guard")) } }
                .onSuccess { state = it }.onFailure { note = it.message ?: "Telefono non raggiungibile" }
            delay(5000)
        }
    }
    fun set(query: String) {
        scope.launch {
            note = runCatching { withContext(Dispatchers.IO) { call(ctx, "/api/guard/set?$query", post = true) } }
                .fold({ "" }, { it.message ?: "Non riuscito" })
            tick++
        }
    }

    Note(note)
    MLGroup("Notifiche") {
        MLSwitchRow("Ricevi su questo telefono", "Controlla gli avvisi ogni 10 secondi", ClientService.running.value) { on ->
            val service = Intent(ctx, ClientService::class.java)
            if (on) {
                if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                ctx.startForegroundService(service)
            } else ctx.stopService(service)
        }
    }
    val s = state ?: return
    MLGroup("Sorveglianza") {
        MLSwitchRow("Movimento", "Con la fotocamera; salva una foto", s.getBoolean("motion")) { set("motion=" + if (it) 1 else 0) }
        MLSwitchRow("Rumore", "Con il microfono", s.getBoolean("noise")) { set("noise=" + if (it) 1 else 0) }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("Sensibilità")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Bassa", "Media", "Alta").forEachIndexed { i, name ->
                FilterChip(s.getInt("sens") == i, { set("sens=$i") }, { Text(name) })
            }
        }
        Text("Fotocamera")
        val cameras = s.getJSONArray("cameras")
        for (i in 0 until cameras.length()) {
            val c = cameras.getJSONObject(i)
            FilterChip(s.getString("camera") == c.getString("id"), { set("cam=" + c.getString("id")) }, { Text(c.getString("name")) })
        }
        photo?.let { Image(it.asImageBitmap(), "Movimento", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
    }
    val photos = s.getJSONArray("photos")
    val format = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.ITALY) }
    MLGroup("Foto del movimento") {
        if (photos.length() == 0) Text("Ancora niente", Modifier.padding(20.dp))
        for (i in 0 until minOf(photos.length(), 15)) {
            val id = photos.getLong(i)
            Text(
                format.format(Date(id)) + if (id == selected) "  ▲" else "",
                Modifier.fillMaxWidth().clickable {
                    selected = id
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { picture(callBytes(ctx, "/api/guard/photo?id=$id")) } }
                            .onSuccess { photo = it }
                    }
                }.padding(20.dp)
            )
        }
    }
}

@Composable
fun ScreenPage() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var shot by remember { mutableStateOf<Bitmap?>(null) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    val send = rememberSend { note = it }

    LaunchedEffect(Unit) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { picture(callBytes(ctx, "/api/screen/frame")) } }
                    .onSuccess { shot = it; error = "" }
                    .onFailure { error = it.message ?: "Telefono non raggiungibile"; delay(2000) }
                delay(300)
            }
        }
    }
    Note(error.ifEmpty { note })
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ send("/api/screen/wake") }) { Text("Accendi") }
            OutlinedButton({ send("/api/screen/key?k=back") }) { Text("Indietro") }
            OutlinedButton({ send("/api/screen/key?k=home") }) { Text("Home") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ send("/api/screen/key?k=recents") }) { Text("Recenti") }
            OutlinedButton({ send("/api/screen/key?k=notifications") }) { Text("Notifiche") }
        }
        shot?.let {
            Image(
                it.asImageBitmap(), "Schermo del telefono",
                Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height).pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { p -> send("/api/screen/tap?x=${p.x / size.width}&y=${p.y / size.height}") },
                        onLongPress = { p -> send("/api/screen/tap?long=1&x=${p.x / size.width}&y=${p.y / size.height}") }
                    )
                },
                contentScale = ContentScale.FillBounds
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ send("/api/screen/swipe?x1=0.5&y1=0.75&x2=0.5&y2=0.25") }) { Text("Scorri su") }
            OutlinedButton({ send("/api/screen/swipe?x1=0.5&y1=0.35&x2=0.5&y2=0.8") }) { Text("Giù") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ send("/api/screen/swipe?x1=0.85&y1=0.5&x2=0.15&y2=0.5") }) { Text("Scorri a sinistra") }
            OutlinedButton({ send("/api/screen/swipe?x1=0.15&y1=0.5&x2=0.85&y2=0.5") }) { Text("Destra") }
        }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Testo da scrivere") })
        Button({ send("/api/screen/text?t=" + URLEncoder.encode(text, "UTF-8")) }) { Text("Scrivi nel campo") }
    }
}

/** Manda un file APK al telefono controllato. */
private fun upload(ctx: android.content.Context, uri: Uri): String {
    val length = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    } ?: 0L
    if (length <= 0) error("Dimensione del file sconosciuta")
    val c = openServer(ctx, "/api/apps/install", post = true) {
        it.doOutput = true
        it.setFixedLengthStreamingMode(length)
    }
    try {
        ctx.contentResolver.openInputStream(uri)!!.use { input -> c.outputStream.use { input.copyTo(it, 1 shl 16) } }
        if (c.responseCode != 200) error(c.errorStream?.bufferedReader()?.readText() ?: "Errore ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

@Composable
fun AppsPage(openScreen: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var note by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<JSONObject?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val send = rememberSend { note = it }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            note = "Invio dell'APK…"
            note = runCatching { withContext(Dispatchers.IO) { upload(ctx, uri) } }.getOrElse { it.message ?: "Invio non riuscito" }
        }
    }

    LaunchedEffect(tick) {
        runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/apps")) } }
            .onSuccess { data = it }.onFailure { note = it.message ?: "Telefono non raggiungibile" }
    }

    Note(note)
    MLGroup("Azioni") {
        MLNavRow("Installa un APK", "Scegli il file da questo telefono") { pick.launch("application/vnd.android.package-archive") }
        MLNavRow("Schermo del telefono", "Per confermare e svuotare la cache") { openScreen() }
        MLNavRow("Aggiorna l'elenco", data?.optString("message").orEmpty()) { tick++ }
    }
    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Cerca un'app") }, singleLine = true)
    data?.getJSONArray("apps")?.let { apps ->
        val list = (0 until apps.length()).map { apps.getJSONObject(it) }.filter { it.getString("name").contains(search, ignoreCase = true) }
        MLGroup("${list.size} app") {
            list.forEach { app ->
                val detail = listOf(app.getString("version"), app.getString("size")).filter { it.isNotEmpty() }.joinToString(" · ")
                MLNavRow(app.getString("name"), detail) { chosen = app }
            }
        }
    }
    chosen?.let { app ->
        val name = app.getString("package")
        fun act(action: String) {
            send("/api/apps/$action?package=$name")
            chosen = null
        }
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text(app.getString("name")) },
            text = {
                Column {
                    Text(name, style = MaterialTheme.typography.bodySmall)
                    if (app.getString("cache").isNotEmpty()) Text("Cache: " + app.getString("cache"))
                    if (app.getBoolean("launch")) TextButton({ act("open") }) { Text("Apri sul telefono") }
                    TextButton({ act("info") }) { Text("Cache, dati e arresto") }
                    if (!app.getBoolean("system")) TextButton({ act("uninstall") }) { Text("Disinstalla") }
                }
            },
            confirmButton = { TextButton({ chosen = null }) { Text("Chiudi") } }
        )
    }
}
