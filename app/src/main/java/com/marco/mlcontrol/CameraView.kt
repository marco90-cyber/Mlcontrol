package com.marco.mlcontrol

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.roundToInt

/** Un fotogramma già raddrizzato di [angle] gradi; [dark] se non si vede quasi niente. */
private class Frame(val image: Bitmap, val dark: Boolean, val angle: Int)

/** Gradi di rotazione segnati nel JPEG. */
internal fun exifAngle(bytes: ByteArray) =
    when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

/** Decodifica e ruota una volta sola, fuori dal thread della grafica. */
private fun decode(bytes: ByteArray, rotation: Int): Frame {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Immagine non valida")
    val angle = rotation + exifAngle(bytes)
    var light = 0
    for (i in 0 until 400) {
        val c = bitmap.getPixel((i % 20 * 2 + 1) * bitmap.width / 40, (i / 20 * 2 + 1) * bitmap.height / 40)
        light += maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)
    }
    val image = if (angle % 360 == 0) bitmap else Bitmap.createBitmap(
        bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(angle.toFloat()) }, true
    )
    return Frame(image, light / 400 < 14, angle % 360)
}

private class Lens(val id: String, val name: String, val zoom: Float, val evMin: Int, val evMax: Int, val focus: Boolean, val torch: Boolean)

/** Pizzico con due dita; con un dito sposta l'inquadratura se [canMove], altrimenti la pagina scorre. */
@Composable
private fun Modifier.touch(canMove: Boolean, pinch: (Float) -> Unit, move: (Offset, IntSize) -> Unit): Modifier {
    val free by rememberUpdatedState(canMove)
    val onPinch by rememberUpdatedState(pinch)
    val onMove by rememberUpdatedState(move)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                val two = event.changes.count { it.pressed } > 1
                if (two) onPinch(event.calculateZoom())
                if (two || free) {
                    onMove(event.calculatePan(), size)
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
private fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(shown, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Slider(value, change, valueRange = range)
}

/** Pulsante tondo scuro sopra l'immagine. */
@Composable
fun OverlayButton(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    FilledIconButton(
        onClick, Modifier.size(48.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (on) Color(0xFFFFD54F) else Color.Black.copy(alpha = 0.55f), contentColor = if (on) Color.Black else Color.White
        )
    ) { Icon(icon, label) }
}

private fun percent(value: Float) = "${(value * 100).roundToInt()}%"

/** Vista delle fotocamere dell'altro telefono: si ferma uscendo dalla scheda o dall'app. */
@Composable
fun CameraView() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var cameras by remember { mutableStateOf(listOf<Lens>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf<Frame?>(null) }
    var status by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) } // centro dell'inquadratura, nel verso del sensore
    var exposure by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableIntStateOf(0) }
    var torch by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var focus by remember { mutableFloatStateOf(0f) }
    var panel by remember { mutableStateOf("Zoom") }
    var full by remember { mutableStateOf(false) }

    // l'elenco si richiede finché l'altro telefono non risponde
    LaunchedEffect(Unit) {
        while (cameras.isEmpty()) {
            runCatching { withContext(Dispatchers.IO) { JSONArray(call(ctx, "/api/camera/list")) } }
                .onSuccess { a ->
                    val count = mutableMapOf<String, Int>()
                    cameras = (0 until a.length()).map {
                        val o = a.getJSONObject(it)
                        // "Posteriore (2)" diventa "Posteriore 2", contando per lato
                        val side = o.getString("name").substringBefore(" (")
                        val n = (count[side] ?: 0) + 1
                        count[side] = n
                        Lens(
                            o.getString("id"), if (n == 1) side else "$side $n", o.optDouble("zoom", 1.0).toFloat(),
                            o.optInt("evMin"), o.optInt("evMax"), o.optBoolean("focus"), o.optBoolean("torch")
                        )
                    }
                    status = if (cameras.isEmpty()) "Nessuna fotocamera trovata" else ""
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    status = it.message ?: "Telefono non raggiungibile"
                }
            if (cameras.isEmpty()) delay(3000)
        }
    }
    LaunchedEffect(selected) {
        frame = null
        note = ""
        zoom = 1f
        pan = Offset.Zero
        exposure = 0f
        manual = false
        torch = false
        status = ""
        val id = selected ?: return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val path = "/api/camera/frame?id=$id&zoom=$zoom&ev=${exposure.roundToInt()}&focus=${if (manual) focus else -1f}&torch=${if (torch) 1 else 0}&x=${pan.x}&y=${pan.y}"
                val angle = rotation
                runCatching { withContext(Dispatchers.IO) { decode(callBytes(ctx, path), angle) } }
                    .onSuccess { frame = it; status = "" }
                    .onFailure {
                        if (it is CancellationException) throw it
                        status = it.message ?: "Telefono non raggiungibile"
                        delay(2000)
                    }
                delay(5)
            }
        }
    }
    LaunchedEffect(note) {
        if (note.isNotEmpty()) { delay(3000); note = "" }
    }

    val lens = cameras.firstOrNull { it.id == selected }
    val filter = remember(saturation, contrast) {
        val shift = (1 - contrast) * 128
        val matrix = ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, shift,
            0f, contrast, 0f, 0f, shift,
            0f, 0f, contrast, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        ))
        matrix.timesAssign(ColorMatrix().apply { setToSaturation(saturation) })
        ColorFilter.colorMatrix(matrix)
    }
    fun pinched(by: Float) { lens?.let { zoom = (zoom * by).coerceIn(1f, it.zoom) } }
    /** L'immagine segue il dito: il trascinamento si riporta nel verso del sensore. */
    fun moved(by: Offset, area: IntSize) {
        val f = frame ?: return
        val scale = minOf(area.width.toFloat() / f.image.width, area.height.toFloat() / f.image.height)
        if (scale <= 0f) return
        val dx = -by.x / (f.image.width * scale) / zoom
        val dy = -by.y / (f.image.height * scale) / zoom
        val step = when (f.angle) {
            90 -> Offset(dy, -dx)
            180 -> Offset(-dx, -dy)
            270 -> Offset(-dy, dx)
            else -> Offset(dx, dy)
        }
        val limit = 0.5f - 0.5f / zoom
        pan = Offset((pan.x + step.x).coerceIn(-limit, limit), (pan.y + step.y).coerceIn(-limit, limit))
    }
    fun turn() { rotation = (rotation + 90) % 360 }
    fun photo() { frame?.let { note = saveImage(ctx, it.image, "camera") } }

    @Composable
    fun Picture(modifier: Modifier) {
        frame?.let {
            Image(it.image.asImageBitmap(), "Fotocamera", modifier.touch(zoom > 1f, { by -> pinched(by) }, { by, area -> moved(by, area) }), contentScale = ContentScale.Fit, colorFilter = filter)
        }
    }

    /** Compare solo se quella fotocamera ha il flash; si spegne cambiando fotocamera o uscendo. */
    @Composable
    fun Torch() {
        if (lens?.torch == true) OverlayButton(
            if (torch) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff, if (torch) "Spegni torcia" else "Accendi torcia", torch
        ) { torch = !torch }
    }

    @Composable
    fun Label(text: String, dot: Color? = null) {
        Row(
            Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
            Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }

    if (full && lens != null) Dialog(
        onDismissRequest = { full = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)
    ) {
        Immersive()
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Picture(Modifier.fillMaxSize())
            if (frame == null) CircularProgressIndicator()
            Box(Modifier.align(Alignment.TopCenter).padding(top = 48.dp)) {
                Label(status.ifEmpty { note }.ifEmpty { "${lens.name} · ${"%.1f".format(zoom)}x" })
            }
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Torch()
                OverlayButton(Icons.Outlined.RotateRight, "Ruota") { turn() }
                OverlayButton(Icons.Outlined.PhotoCamera, "Salva foto") { photo() }
                OverlayButton(Icons.Outlined.FullscreenExit, "Esci da tutto schermo") { full = false }
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            cameras.forEach { l ->
                FilterChip(
                    selected == l.id, { selected = l.id }, { Text(l.name) },
                    leadingIcon = {
                        val icon = if (l.name.startsWith("Anteriore")) Icons.Outlined.CameraFront else Icons.Outlined.CameraRear
                        Icon(icon, null, Modifier.size(18.dp))
                    },
                    shape = CircleShape
                )
            }
        }

        // mirino ad altezza fissa: i cursori restano fermi e visibili anche se l'immagine cambia verso
        val tall = (LocalConfiguration.current.screenHeightDp * 0.36f).coerceAtLeast(240f).dp
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxWidth().height(tall).clip(RoundedCornerShape(28.dp)).background(Color(0xFF1B1B1F)),
                contentAlignment = Alignment.Center
            ) {
                Picture(Modifier.fillMaxSize())
                when {
                    status.isNotEmpty() -> Text(
                        status, Modifier.padding(32.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp)).padding(16.dp),
                        color = Color.White, textAlign = TextAlign.Center
                    )
                    lens == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.Videocam, null, Modifier.size(48.dp), tint = Color.White)
                        Text(if (cameras.isEmpty()) "Cerco le fotocamere…" else "Scegli una fotocamera", color = Color.White)
                    }
                    frame == null -> CircularProgressIndicator()
                }
                if (lens != null) {
                    Box(Modifier.align(Alignment.TopStart).padding(14.dp)) {
                        when {
                            note.isNotEmpty() -> Label(note)
                            frame != null && status.isEmpty() -> Label("In diretta", Color(0xFFFF5449))
                        }
                    }
                    Row(Modifier.align(Alignment.BottomCenter).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OverlayButton(Icons.Outlined.Stop, "Ferma") { selected = null }
                        Torch()
                        OverlayButton(Icons.Outlined.RotateRight, "Ruota") { turn() }
                        OverlayButton(Icons.Outlined.PhotoCamera, "Salva foto") { photo() }
                        OverlayButton(Icons.Outlined.Fullscreen, "Tutto schermo") { full = true }
                    }
                }
            }
        }

        if (lens != null) {
            if (frame?.dark == true && status.isEmpty()) Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp), RoundedCornerShape(20.dp), colors.tertiaryContainer, colors.onTertiaryContainer
            ) {
                Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val more = exposure < lens.evMax
                    Text(
                        if (lens.torch && !torch) "Immagine molto buia: prova la torcia" else if (more) "Immagine molto buia" else "Ancora buio: la stanza è senza luce o l'obiettivo è coperto",
                        Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium
                    )
                    if (more) TextButton({ exposure = lens.evMax.toFloat(); panel = "Luce" }) { Text("Schiarisci") }
                }
            }

            // una regolazione alla volta: il mirino resta visibile mentre si sposta il cursore
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val panels = listOfNotNull(
                        "Zoom".takeIf { lens.zoom > 1f }, "Luce".takeIf { lens.evMax > lens.evMin }, "Fuoco".takeIf { lens.focus }, "Colore"
                    )
                    val open = if (panel in panels) panel else panels.first()
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        panels.forEachIndexed { i, name ->
                            SegmentedButton(open == name, { panel = name }, SegmentedButtonDefaults.itemShape(i, panels.size), icon = {}) {
                                Text(name, maxLines = 1)
                            }
                        }
                    }
                    when (open) {
                        "Zoom" -> {
                            Control("Zoom", zoom, 1f..lens.zoom, "${"%.1f".format(zoom)}x") { zoom = it }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1f, 2f, 5f, 10f).filter { it <= lens.zoom }.forEach { z ->
                                    FilterChip(zoom == z, { zoom = z }, { Text("${z.toInt()}x") }, shape = CircleShape)
                                }
                            }
                        }
                        "Luce" -> Control(
                            "Esposizione", exposure, lens.evMin.toFloat()..lens.evMax.toFloat(),
                            exposure.roundToInt().let { if (it > 0) "+$it" else "$it" }
                        ) { exposure = it }
                        "Fuoco" -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(!manual, { manual = false }, { Text("Automatico") }, shape = CircleShape)
                                FilterChip(manual, { manual = true }, { Text("Manuale") }, shape = CircleShape)
                            }
                            if (manual) Control("Lontano ↔ vicino", focus, 0f..1f, percent(focus)) { focus = it }
                        }
                        else -> {
                            Control("Saturazione", saturation, 0f..2f, percent(saturation)) { saturation = it }
                            Control("Contrasto", contrast, 0.5f..2f, percent(contrast)) { contrast = it }
                        }
                    }
                    TextButton({
                        zoom = 1f; pan = Offset.Zero; exposure = 0f; saturation = 1f; contrast = 1f; rotation = 0; manual = false; focus = 0f
                    }, Modifier.align(Alignment.End)) { Text("Ripristina tutto") }
                }
            }
        }
    }
}
