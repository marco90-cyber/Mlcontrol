package com.marco.mlcontrol

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogRows(log: JSONArray) {
    val format = remember { SimpleDateFormat("dd/MM HH:mm", Locale.ITALY) }
    if (log.length() == 0) Text("Nessun accesso", Modifier.fillMaxWidth().padding(20.dp))
    for (i in log.length() - 1 downTo maxOf(0, log.length() - 15)) {
        val e = log.getJSONObject(i)
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(format.format(Date(e.getLong("time"))) + " · " + e.getString("ip"), style = MaterialTheme.typography.labelMedium)
            Text(e.getString("text"))
        }
    }
}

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
fun RemoteControls() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var problem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var speak by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(tick) {
        while (true) {
            runCatching {
                withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/cmd/state")) }
            }.onSuccess { state = it }
            delay(5000)
        }
    }
    fun send(path: String) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { call(ctx, path, post = true) } }
                .onSuccess { problem = ""; tick++ }
                .onFailure { problem = it.message ?: "Comando non riuscito" }
        }
    }

    if (problem.isNotEmpty()) Text(problem, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
    val torch = state?.optBoolean("torch") == true
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ActionTile(if (torch) "Spegni torcia" else "Accendi torcia", Icons.Outlined.FlashlightOn, Modifier.weight(1f)) {
            send("/api/cmd/torch?on=" + if (torch) "0" else "1")
        }
        ActionTile("Vibra", Icons.Outlined.Vibration, Modifier.weight(1f)) { send("/api/cmd/vibrate") }
    }
    state?.optJSONArray("volumes")?.let { volumes ->
        MLGroup("Volume") {
            for (i in 0 until volumes.length()) {
                val v = volumes.getJSONObject(i)
                val id = v.getString("id")
                val max = v.getInt("max")
                var value by remember(id, v.getInt("value")) { mutableFloatStateOf(v.getInt("value").toFloat()) }
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text("${v.getString("name")}: ${value.toInt()} di $max")
                    Slider(value, { value = it }, valueRange = 0f..max.toFloat(),
                        onValueChangeFinished = { send("/api/cmd/volume?stream=$id&value=${value.toInt()}") })
                }
            }
        }
    }
    HeroCard {
        Text("Messaggio sul telefono", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), label = { Text("Scrivi qui") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Leggi ad alta voce", Modifier.weight(1f))
            Switch(speak, { speak = it })
        }
        Button(
            onClick = {
                send("/api/cmd/message?speak=${if (speak) 1 else 0}&text=" + URLEncoder.encode(message, "UTF-8"))
                message = ""
            },
            enabled = message.isNotBlank(), modifier = Modifier.fillMaxWidth()
        ) { Text("Invia") }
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
