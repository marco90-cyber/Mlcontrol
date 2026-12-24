package com.marco.mlcontrol

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.roundToInt

private fun decode(bytes: ByteArray): Bitmap {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Immagine non valida")
    val angle = when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(angle) }, true)
}

private class Lens(val id: String, val name: String, val zoom: Float, val evMin: Int, val evMax: Int, val focus: Boolean)

@Composable
private fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Slider(value, change, valueRange = range)
}

/** Vista delle fotocamere dell'altro telefono: si ferma uscendo dalla scheda o dall'app. */
@Composable
fun CameraView() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var cameras by remember { mutableStateOf(listOf<Lens>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }
    var zoom by remember { mutableFloatStateOf(1f) }
    var exposure by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var focus by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { JSONArray(call(ctx, "/api/camera/list")) } }
            .onSuccess { a ->
                cameras = (0 until a.length()).map {
                    val o = a.getJSONObject(it)
                    Lens(o.getString("id"), o.getString("name"), o.optDouble("zoom", 1.0).toFloat(), o.optInt("evMin"), o.optInt("evMax"), o.optBoolean("focus"))
                }
            }
            .onFailure { status = it.message ?: "Telefono non raggiungibile" }
    }
    LaunchedEffect(selected) {
        picture = null
        zoom = 1f
        exposure = 0f
        manual = false
        val id = selected ?: return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val path = "/api/camera/frame?id=$id&zoom=$zoom&ev=${exposure.roundToInt()}&focus=${if (manual) focus else -1f}"
                runCatching { withContext(Dispatchers.IO) { decode(callBytes(ctx, path)) } }
                    .onSuccess { picture = it; status = "" }
                    .onFailure { status = it.message ?: "Telefono non raggiungibile"; delay(2000) }
                delay(200)
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cameras.forEach { lens ->
            FilterChip(selected == lens.id, { selected = if (selected == lens.id) null else lens.id }, { Text(lens.name) })
        }
        if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)
        val shown = remember(picture, rotation) {
            picture?.let {
                if (rotation == 0) it
                else Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
            }
        }
        val colors = remember(saturation, contrast) {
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
        shown?.let {
            Image(it.asImageBitmap(), "Fotocamera", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, colorFilter = colors)
        }
        cameras.firstOrNull { it.id == selected }?.let { lens ->
            if (lens.zoom > 1f) Control("Zoom ${"%.1f".format(zoom)}x", zoom, 1f..lens.zoom) { zoom = it }
            if (lens.evMax > lens.evMin) {
                Control("Esposizione ${exposure.roundToInt()}", exposure, lens.evMin.toFloat()..lens.evMax.toFloat()) { exposure = it }
            }
            if (lens.focus) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!manual, { manual = false }, { Text("Fuoco automatico") })
                    FilterChip(manual, { manual = true }, { Text("Manuale") })
                }
                if (manual) Control("Fuoco: lontano ↔ vicino", focus, 0f..1f) { focus = it }
            }
            Control("Saturazione", saturation, 0f..2f) { saturation = it }
            Control("Contrasto", contrast, 0.5f..2f) { contrast = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ rotation = (rotation + 90) % 360 }) { Text("Ruota") }
                OutlinedButton({ zoom = 1f; exposure = 0f; saturation = 1f; contrast = 1f; rotation = 0; manual = false; focus = 0f }) { Text("Ripristina") }
            }
        }
    }
}
