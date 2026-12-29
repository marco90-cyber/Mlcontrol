package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun guardPhoto(ctx: Context, id: Long, small: Boolean): Bitmap {
    val bytes = callBytes(ctx, "/api/guard/photo?id=$id")
    val options = BitmapFactory.Options().apply { inSampleSize = if (small) 4 else 1 }
    val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("Immagine non valida")
    val angle = exifAngle(bytes)
    return if (angle == 0) image
    else Bitmap.createBitmap(image, 0, 0, image.width, image.height, android.graphics.Matrix().apply { postRotate(angle.toFloat()) }, true)
}

fun batteryFree(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

/** Senza questa eccezione Android può addormentare la ricezione degli avvisi. */
@SuppressLint("BatteryLife")
fun askBattery(ctx: Context) {
    if (batteryFree(ctx)) return
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
    }
}

/** Interruttore che riceve gli avvisi del telefono controllato come notifiche su questo. */
@Composable
fun NotifySwitch(title: String, note: String) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askBattery(ctx) }
    MLSwitchRow(title, note, ClientService.running.value) { on ->
        ClientService.turn(ctx, on)
        if (on) {
            if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else askBattery(ctx)
        }
    }
}

/** Sorveglianza: movimento e rumore, con le foto scattate. */
@Composable
fun GuardPage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var viewing by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(9) }
    val thumbs = remember { mutableStateMapOf<Long, Bitmap>() }
    val s = poll(api, "/api/guard", tick) { problem = it }

    fun send(path: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api("/api/guard/$path", true) }
                note = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.message ?: "Non riuscito"
            }
            tick++
        }
    }

    val motion = s?.getBoolean("motion") == true
    val noise = s?.getBoolean("noise") == true
    val active = motion || noise
    val message = note.ifEmpty { problem }
    val bad = message.isNotEmpty()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp),
        if (bad) colors.errorContainer else if (active) colors.primaryContainer else colors.surfaceContainerHigh,
        if (bad) colors.onErrorContainer else if (active) colors.onPrimaryContainer else colors.onSurface
    ) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (active) Icons.Outlined.Shield else Icons.Outlined.RemoveModerator, null, Modifier.size(40.dp))
            Column {
                Text(
                    if (s == null) "Sorveglianza" else if (active) "Sorveglianza attiva" else "Sorveglianza spenta",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                )
                Text(
                    message.ifEmpty {
                        if (motion && noise) "Controlla movimento e rumore" else if (motion) "Controlla il movimento"
                        else if (noise) "Controlla il rumore" else "Accendi movimento o rumore qui sotto"
                    }, style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
    if (s == null) {
        if (!bad) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        WatchTile("Movimento", if (s.optBoolean("cameraOn", true)) "Con la fotocamera" else "Fotocamera spenta in MlServer", Icons.Outlined.DirectionsRun, motion) {
            send("set?motion=" + if (motion) 0 else 1)
        }
        WatchTile("Rumore", if (s.optBoolean("micOn", true)) "Con il microfono" else "Microfono spento in MlServer", Icons.Outlined.GraphicEq, noise) {
            send("set?noise=" + if (noise) 0 else 1)
        }
    }
    MLGroup("Notifiche") { NotifySwitch("Avvisami su questo telefono", "Movimento e rumori arrivano subito come notifiche") }

    TitleCard("Regolazioni", Icons.Outlined.Tune) {
        Text("Sensibilità", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Bassa", "Media", "Alta").forEachIndexed { i, name ->
                SegmentedButton(s.getInt("sens") == i, { send("set?sens=$i") }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(name) }
            }
        }
        Text("Fotocamera", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cameras = s.getJSONArray("cameras")
            for (i in 0 until cameras.length()) {
                val c = cameras.getJSONObject(i)
                FilterChip(s.getString("camera") == c.getString("id"), { send("set?cam=" + c.getString("id")) }, { Text(c.getString("name")) }, shape = CircleShape)
            }
        }
    }

    val photos = remember(s) { s.getJSONArray("photos").let { a -> (0 until a.length()).map { a.getLong(it) } } }
    val time = remember { SimpleDateFormat("d MMM HH:mm", Locale.ITALY) }
    // le miniature si scaricano una alla volta e restano in memoria
    LaunchedEffect(photos, limit) {
        thumbs.keys.filter { it !in photos }.forEach { thumbs.remove(it) }
        photos.take(limit).filter { it !in thumbs }.forEach { id ->
            runCatching { withContext(Dispatchers.IO) { guardPhoto(ctx, id, true) } }
                .onSuccess { thumbs[id] = it }.onFailure { if (it is CancellationException) throw it }
        }
    }
    TitleCard("Foto del movimento", Icons.Outlined.PhotoLibrary) {
        if (photos.isEmpty()) Text("Ancora niente. Quando qualcosa si muove, qui trovi la foto.", color = colors.onSurfaceVariant)
        photos.take(limit).chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { id ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { viewing = id }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                            val picture = thumbs[id]
                            if (picture == null) Icon(Icons.Outlined.Image, null, tint = colors.onSurfaceVariant)
                            else Image(picture.asImageBitmap(), "Movimento", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        Text(time.format(Date(id)), Modifier.padding(4.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (photos.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ clearing = true }) { Text("Cancella tutte", color = colors.error) }
            if (photos.size > limit) TextButton({ limit += 9 }) { Text("Mostra altre") }
        }
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Cancellare le foto?") },
        text = { Text("Si cancellano ${photos.size} foto dal telefono controllato. Non si può annullare.") },
        confirmButton = { TextButton({ clearing = false; send("clear") }) { Text("Cancella", color = colors.error) } },
        dismissButton = { TextButton({ clearing = false }) { Text("Annulla") } }
    )
    viewing?.let { id -> GuardViewer(id, photos, { viewing = it }) { viewing = null } }
}

@Composable
private fun RowScope.WatchTile(name: String, note: String, icon: ImageVector, on: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        toggle, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(24.dp),
        color = if (on) colors.primary else colors.surfaceContainerHigh, contentColor = if (on) colors.onPrimary else colors.onSurface
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(28.dp))
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall)
            Text(if (on) "Attivo" else "Spento", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun GuardViewer(id: Long, all: List<Long>, show: (Long) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Immersive()
        var picture by remember(id) { mutableStateOf<Bitmap?>(null) }
        var note by remember(id) { mutableStateOf("") }
        LaunchedEffect(id) {
            runCatching { withContext(Dispatchers.IO) { guardPhoto(ctx, id, false) } }.onSuccess { picture = it }
                .onFailure { if (it is CancellationException) throw it; note = "Foto non disponibile" }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            picture?.let { Image(it.asImageBitmap(), "Movimento", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (picture == null && note.isEmpty()) CircularProgressIndicator()
            Text(
                note.ifEmpty { remember(id) { SimpleDateFormat("EEEE d MMMM, HH:mm:ss", Locale.ITALY).format(Date(id)) } },
                Modifier.align(Alignment.TopCenter).padding(top = 48.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp), color = Color.White
            )
            val at = all.indexOf(id)
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (at > 0) OverlayButton(Icons.Outlined.ChevronLeft, "Più recente") { show(all[at - 1]) }
                OverlayButton(Icons.Outlined.Download, "Salva") { picture?.let { note = saveImage(ctx, it, "movimento") } }
                OverlayButton(Icons.Outlined.Close, "Chiudi") { close() }
                if (at in 0 until all.lastIndex) OverlayButton(Icons.Outlined.ChevronRight, "Precedente") { show(all[at + 1]) }
            }
        }
    }
}
