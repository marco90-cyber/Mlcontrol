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

/** Vista delle fotocamere dell'altro telefono: si ferma uscendo dalla scheda o dall'app. */
@Composable
fun CameraView() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var cameras by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { JSONArray(call(ctx, "/api/camera/list")) } }
            .onSuccess { a ->
                cameras = (0 until a.length()).map { a.getJSONObject(it).getString("id") to a.getJSONObject(it).getString("name") }
            }
            .onFailure { status = it.message ?: "Telefono non raggiungibile" }
    }
    LaunchedEffect(selected) {
        picture = null
        val id = selected ?: return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { decode(callBytes(ctx, "/api/camera/frame?id=$id")) } }
                    .onSuccess { picture = it; status = "" }
                    .onFailure { status = it.message ?: "Telefono non raggiungibile"; delay(2000) }
                delay(200)
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cameras.forEach { (id, name) ->
            FilterChip(selected == id, { selected = if (selected == id) null else id }, { Text(name) })
        }
        if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)
        picture?.let {
            Image(it.asImageBitmap(), "Fotocamera", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        }
    }
}
