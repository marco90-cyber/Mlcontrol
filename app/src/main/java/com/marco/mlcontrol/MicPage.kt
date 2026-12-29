package com.marco.mlcontrol

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.log10
import kotlin.math.sqrt

/** Riproduce l'audio del telefono controllato finché la coroutine è attiva; [level] riceve il volume da 0 a 1. */
private suspend fun listen(ctx: Context, level: (Float) -> Unit) = withContext(Dispatchers.IO) {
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
                var sum = 0.0
                for (i in 0 until filled step 2) {
                    val sample = (buffer[i].toInt() and 255 or (buffer[i + 1].toInt() shl 8)) / 32768.0
                    sum += sample * sample
                }
                // da -60 dB (silenzio) a 0 dB (massimo)
                level(((20 * log10(sqrt(sum / (filled / 2)) + 1e-6) + 60) / 60).toFloat().coerceIn(0f, 1f))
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
fun MicPage() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var levels by remember { mutableStateOf(listOf<Float>()) }
    var count by remember { mutableIntStateOf(0) }

    // l'ascolto si ferma uscendo dalla pagina o dall'app
    LaunchedEffect(listening) {
        levels = emptyList()
        count = 0
        if (!listening) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                listen(ctx) { levels = (levels + it).takeLast(40); count++ }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Ascolto interrotto"
            }
            listening = false
        }
    }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp),
        if (listening) colors.primaryContainer else colors.surfaceContainerHigh, if (listening) colors.onPrimaryContainer else colors.onSurface
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // ogni blocco dura un decimo di secondo
            val seconds = count / 10
            Text(
                if (!listening) "Ascolto dal vivo" else if (count == 0) "Collegamento…" else "%d:%02d".format(seconds / 60, seconds % 60),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold
            )
            Canvas(Modifier.fillMaxWidth().height(96.dp)) {
                val step = size.width / 40
                for (i in 0 until 40) {
                    val value = levels.getOrNull(i - (40 - levels.size)) ?: 0f
                    val height = (value * size.height).coerceAtLeast(4.dp.toPx())
                    drawRoundRect(
                        if (listening) colors.primary else colors.outlineVariant, Offset(i * step + step * 0.2f, (size.height - height) / 2),
                        Size(step * 0.6f, height), CornerRadius(step)
                    )
                }
            }
            Button(
                { problem = ""; listening = !listening }, Modifier.size(96.dp), shape = CircleShape, contentPadding = PaddingValues(0.dp),
                colors = if (listening) ButtonDefaults.buttonColors(colors.error, colors.onError) else ButtonDefaults.buttonColors()
            ) { Icon(if (listening) Icons.Outlined.Stop else Icons.Outlined.Mic, if (listening) "Ferma" else "Ascolta", Modifier.size(40.dp)) }
            Text(
                problem.ifEmpty { if (listening) "Tocca per fermare" else "Tocca per ascoltare. Si ferma uscendo da questa pagina." },
                color = if (problem.isEmpty()) LocalContentColor.current else colors.error, textAlign = TextAlign.Center
            )
        }
    }
    Text(
        "Sull'altro telefono compare una notifica mentre ascolti.", Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
    )
}
