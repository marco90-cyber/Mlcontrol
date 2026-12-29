package com.marco.mlcontrol

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Riproduce l'audio del telefono controllato finché la coroutine è attiva. */
private suspend fun listen(ctx: Context) = withContext(Dispatchers.IO) {
    val c = openServer(ctx, "/api/mic")
    var track: AudioTrack? = null
    try {
        if (c.responseCode != 200) error(c.errorStream?.bufferedReader()?.readText() ?: "Errore ${c.responseCode}")
        val format = AudioFormat.Builder().setSampleRate(MIC_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val player = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(format).setBufferSizeInBytes(MIC_RATE).build()
        track = player
        player.play()
        val input = c.inputStream
        val buffer = ByteArray(3200)
        var filled = 0
        while (currentCoroutineContext().isActive) {
            val n = input.read(buffer, filled, buffer.size - filled)
            if (n < 0) break
            filled += n
            if (filled == buffer.size) {
                player.write(buffer, 0, filled)
                filled = 0
            }
        }
    } finally {
        track?.release()
        c.disconnect()
    }
}

@Composable
fun MicControl() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var problem by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }

    // l'ascolto si ferma uscendo dalla pagina o dall'app
    LaunchedEffect(listening) {
        if (!listening) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            runCatching { listen(ctx) }.onFailure { if (isActive) problem = it.message ?: "Ascolto interrotto" }
            listening = false
        }
    }
    if (problem.isNotEmpty()) Text(problem, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
    MLGroup("Microfono") {
        MLSwitchRow("Ascolta dal vivo", "Si ferma uscendo da questa pagina", listening) { problem = ""; listening = it }
    }
}

@Composable
fun UpdateControl() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var remote by remember { mutableStateOf("Tocca per aggiornare MlServer sul telefono") }

    LaunchedEffect(Unit) {
        while (true) {
            runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/cmd/update")) } }.onSuccess {
                val note = it.optString("message")
                remote = "Versione ${it.optString("version")}. " + note.ifEmpty { "Tocca per aggiornare" }
            }
            delay(5000)
        }
    }
    MLGroup("MlServer sul telefono controllato") {
        MLNavRow("Aggiorna da remoto", remote) {
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { call(ctx, "/api/cmd/update", post = true) } }
                    .onFailure { remote = it.message ?: "Comando non riuscito" }
            }
        }
    }
    MLGroup("Questa app") {
        MLNavRow("Cerca aggiornamenti", "Versione ${AppUpdate.installedName(ctx)}") { AppUpdate.open(ctx) }
    }
}
