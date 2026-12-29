package com.marco.mlcontrol

import android.view.WindowManager
import android.content.ContentValues
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.roundToInt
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
import kotlinx.coroutines.CancellationException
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

/** Vero se il fotogramma è tutto nero: di solito lo schermo dell'altro telefono è spento. */
private fun isBlack(image: Bitmap): Boolean {
    val row = IntArray(image.width)
    for (y in 0 until image.height step 4) {
        image.getPixels(row, 0, image.width, 0, y, image.width, 1)
        for (x in row.indices step 2) {
            val c = row[x]
            if ((c shr 16 and 255) > 24 || (c shr 8 and 255) > 24 || (c and 255) > 24) return false
        }
    }
    return true
}

/** Tocchi, pressioni lunghe e trascinamenti fatti sull'immagine, ripetuti sull'altro telefono. */
private fun Modifier.remoteTouch(send: (String) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        var last = down
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { c -> c.id == down.id } ?: break
            change.consume()
            last = change
            if (!change.pressed) break
        }
        val ms = last.uptimeMillis - down.uptimeMillis
        val from = down.position
        val to = last.position
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        if ((to - from).getDistance() < viewConfiguration.touchSlop * 2) {
            send("/api/screen/tap?x=${from.x / w}&y=${from.y / h}" + if (ms > 500) "&long=1" else "")
        } else {
            send("/api/screen/swipe?x1=${from.x / w}&y1=${from.y / h}&x2=${to.x / w}&y2=${to.y / h}&ms=$ms")
        }
    }
}

/** Avviso sopra l'immagine nera; intorno al pulsante i tocchi passano comunque all'altro telefono. */
@Composable
private fun ScreenOff(wake: () -> Unit) {
    Column(
        Modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Outlined.Bedtime, null, Modifier.size(40.dp), tint = Color.White)
        Text("Lo schermo sembra spento", color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        Button(wake) { Text("Accendi") }
    }
}

/** Comando piccolo con icona e nome. */
@Composable
private fun SmallTile(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
        ) {
            Icon(icon, null)
            Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun ScreenPage() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var shot by remember { mutableStateOf<Bitmap?>(null) }
    var black by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    val send = rememberSend { note = it }
    var full by rememberSaveable { mutableStateOf(false) }
    fun key(k: String) = send("/api/screen/key?k=$k")

    LaunchedEffect(Unit) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    withContext(Dispatchers.IO) { picture(callBytes(ctx, "/api/screen/frame")).let { it to isBlack(it) } }
                }
                    .onSuccess { shot = it.first; black = it.second; error = "" }
                    .onFailure {
                        if (it is CancellationException) throw it
                        error = it.message ?: "Telefono non raggiungibile"
                        delay(2000)
                    }
                delay(30)
            }
        }
    }
    if (full) FullScreen(shot, black, error.ifEmpty { note }, send) { full = false }

    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // stato: due righe sempre presenti, così l'anteprima non si sposta quando arriva un messaggio
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                val (title, dot) = when {
                    error.isNotEmpty() -> "Schermo non disponibile" to colors.error
                    shot == null -> "Collegamento…" to colors.outline
                    black -> "Schermo spento" to colors.outline
                    else -> "In diretta" to colors.primary
                }
                Box(Modifier.size(12.dp).background(dot, CircleShape))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        error.ifEmpty { note }.ifEmpty { "Tocca, tieni premuto o scorri sull'anteprima" },
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
                    )
                }
            }
        }

        // anteprima intera in una cornice, senza dover scorrere la pagina per vederla
        val tallest = (LocalConfiguration.current.screenHeightDp * 0.55f).dp
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(32.dp), color = Color(0xFF1B1B1F), shadowElevation = 6.dp) {
                val ratio = shot?.let { it.width.toFloat() / it.height } ?: (9f / 20f)
                Box(
                    Modifier.padding(7.dp).heightIn(max = tallest).aspectRatio(ratio)
                        .clip(RoundedCornerShape(25.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    shot?.let {
                        Image(
                            it.asImageBitmap(), "Schermo del telefono",
                            Modifier.fillMaxSize().alpha(if (error.isEmpty()) 1f else 0.4f).remoteTouch(send),
                            contentScale = ContentScale.FillBounds
                        )
                    }
                    when {
                        error.isNotEmpty() -> Icon(Icons.Outlined.CloudOff, null, Modifier.size(40.dp), tint = Color.White)
                        shot == null -> CircularProgressIndicator()
                        black -> ScreenOff { send("/api/screen/wake") }
                    }
                }
            }
        }

        // i tre tasti di Android, sotto lo schermo come su un telefono
        Surface(Modifier.fillMaxWidth(), shape = CircleShape, color = colors.surfaceContainerHigh) {
            Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton({ key("back") }, Modifier.weight(1f)) { Icon(Icons.Outlined.ArrowBack, "Indietro") }
                IconButton({ key("home") }, Modifier.weight(1f)) { Icon(Icons.Outlined.Home, "Home") }
                IconButton({ key("recents") }, Modifier.weight(1f)) { Icon(Icons.Outlined.ViewCarousel, "Recenti") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton({ send("/api/screen/wake") }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                Icon(Icons.Outlined.LightMode, null)
                Spacer(Modifier.width(8.dp))
                Text("Accendi")
            }
            // il blocco di Android spegne subito lo schermo
            FilledTonalButton({ key("lock") }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                Icon(Icons.Outlined.Bedtime, null)
                Spacer(Modifier.width(8.dp))
                Text("Spegni")
            }
        }
        Button({ full = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Icon(Icons.Outlined.Fullscreen, null)
            Spacer(Modifier.width(8.dp))
            Text("Usa a tutto schermo")
        }

        listOf(
            Triple("Notifiche", Icons.Outlined.Notifications) { key("notifications") },
            Triple("Imp. rapide", Icons.Outlined.Tune) { key("quick") },
            Triple("Salva foto", Icons.Outlined.PhotoCamera) { shot?.let { note = saveImage(ctx, it, "schermo") }; Unit },
            Triple("Menu riavvio", Icons.Outlined.PowerSettingsNew) { key("power") }
        ).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (name, icon, action) -> SmallTile(name, icon, Modifier.weight(1f), action) }
            }
        }

        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Fluidità", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Con più fotogrammi Android chiede una conferma sull'altro telefono: toccala dall'anteprima.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ send("/api/screen/fast?on=1") }) { Text("Più fotogrammi") }
                    OutlinedButton({ send("/api/screen/fast?on=0") }) { Text("Normale") }
                }
            }
        }

        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Scrivi sul telefono", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(),
                    label = { Text("Tocca prima il campo di testo") }, shape = RoundedCornerShape(16.dp),
                    trailingIcon = {
                        IconButton({ send("/api/screen/text?t=" + URLEncoder.encode(text, "UTF-8")) }, enabled = text.isNotEmpty()) {
                            Icon(Icons.Outlined.Send, "Scrivi")
                        }
                    }
                )
            }
        }
    }
}

/** Salva un'immagine in Immagini/MLControl su questo telefono. */
fun saveImage(ctx: android.content.Context, image: Bitmap, name: String): String {
    if (Build.VERSION.SDK_INT < 29) return "Serve Android 10 su questo telefono"
    return runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name-${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MLControl")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        ctx.contentResolver.openOutputStream(uri)!!.use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        "Salvata in Immagini/MLControl"
    }.getOrDefault("Immagine non salvata")
}

/** Dentro un Dialog: occupa tutto il display, nasconde le barre e tiene acceso lo schermo. */
@Composable
fun Immersive() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        (view.parent as? DialogWindowProvider)?.window?.let { window ->
            // la finestra di un Dialog parte sotto la barra di stato: la si allarga a tutto il display
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            window.attributes = window.attributes.apply {
                if (Build.VERSION.SDK_INT >= 30) {
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            WindowCompat.getInsetsController(window, view).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Lo schermo del telefono controllato a tutto schermo: si tocca e si scorre come un telefono.
 * Il pulsante tondo, che si può spostare, apre tasti, strumenti e l'uscita.
 */
@Composable
private fun FullScreen(shot: Bitmap?, black: Boolean, message: String, send: (String) -> Unit, exit: () -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var button by remember { mutableStateOf(Offset(24f, 200f)) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    fun key(k: String) = send("/api/screen/key?k=$k")

    // il tasto Indietro di questo telefono vale come Indietro su quello controllato
    Dialog(
        onDismissRequest = { if (menu) menu = false else key("back") },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)
    ) {
        Immersive()
        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { area = it }, contentAlignment = Alignment.Center) {
            shot?.let {
                Image(
                    it.asImageBitmap(), "Schermo del telefono",
                    Modifier.aspectRatio(it.width.toFloat() / it.height).remoteTouch(send),
                    contentScale = ContentScale.FillBounds
                )
            } ?: CircularProgressIndicator()
            if (black && shot != null) ScreenOff { send("/api/screen/wake") }

            val note = message.ifEmpty { saved }
            if (note.isNotEmpty()) Surface(Modifier.align(Alignment.TopCenter).padding(32.dp), shape = MaterialTheme.shapes.medium) {
                Text(note, Modifier.padding(12.dp))
            }

            FloatingActionButton(
                onClick = { menu = !menu },
                modifier = Modifier.align(Alignment.TopStart)
                    .offset { IntOffset(button.x.roundToInt(), button.y.roundToInt()) }
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            button = Offset(
                                (button.x + drag.x).coerceIn(0f, (area.width - size.width).coerceAtLeast(0).toFloat()),
                                (button.y + drag.y).coerceIn(0f, (area.height - size.height).coerceAtLeast(0).toFloat())
                            )
                        }
                    }
            ) { Icon(if (menu) Icons.Outlined.Close else Icons.Outlined.Widgets, "Opzioni") }

            if (menu) Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp), shape = MaterialTheme.shapes.large) {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    @Composable
                    fun Group(title: String, items: List<Triple<String, ImageVector, () -> Unit>>) {
                        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 6.dp))
                        items.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (name, icon, action) ->
                                    TextButton({ menu = false; saved = ""; action() }, Modifier.weight(1f)) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(icon, null)
                                            Text(name, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Group("Tasti", listOf(
                        Triple("Indietro", Icons.Outlined.ArrowBack) { key("back") },
                        Triple("Home", Icons.Outlined.Home) { key("home") },
                        Triple("Recenti", Icons.Outlined.ViewCarousel) { key("recents") },
                        Triple("Notifiche", Icons.Outlined.Notifications) { key("notifications") },
                        Triple("Impostazioni rapide", Icons.Outlined.Tune) { key("quick") },
                        Triple("Menu riavvio", Icons.Outlined.PowerSettingsNew) { key("power") }
                    ))
                    Group("Strumenti", listOf(
                        Triple("Più fotogrammi", Icons.Outlined.Speed) { send("/api/screen/fast?on=1") },
                        Triple("Schermo normale", Icons.Outlined.SlowMotionVideo) { send("/api/screen/fast?on=0") },
                        Triple("Accendi schermo", Icons.Outlined.LightMode) { send("/api/screen/wake") },
                        Triple("Spegni schermo", Icons.Outlined.Bedtime) { key("lock") },
                        Triple("Scrivi testo", Icons.Outlined.Keyboard) { writing = true },
                        Triple("Salva schermata", Icons.Outlined.PhotoCamera) { shot?.let { saved = saveImage(ctx, it, "schermo") } },
                        Triple("Torcia sì", Icons.Outlined.FlashlightOn) { send("/api/cmd/torch?on=1") },
                        Triple("Torcia no", Icons.Outlined.FlashlightOff) { send("/api/cmd/torch?on=0") },
                        Triple("Fai suonare", Icons.Outlined.NotificationsActive) { send("/api/ring") },
                        Triple("Ferma suono", Icons.Outlined.NotificationsOff) { send("/api/stop") }
                    ))
                    Button({ exit() }, Modifier.fillMaxWidth()) { Text("Esci da tutto schermo") }
                }
            }
        }
        if (writing) AlertDialog(
            onDismissRequest = { writing = false },
            title = { Text("Scrivi sul telefono") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Tocca prima il campo di testo") }) },
            confirmButton = {
                TextButton({
                    send("/api/screen/text?t=" + URLEncoder.encode(text, "UTF-8"))
                    writing = false
                }) { Text("Scrivi") }
            },
            dismissButton = { TextButton({ writing = false }) { Text("Annulla") } }
        )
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
