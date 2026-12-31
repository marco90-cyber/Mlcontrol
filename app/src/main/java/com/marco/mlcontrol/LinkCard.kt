package com.marco.mlcontrol

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

private const val TAILSCALE = "com.tailscale.ipn"

/** Indirizzi dati da Tailscale: 100.64.0.0/10 o i nomi .ts.net. */
private fun isTailscale(host: String): Boolean {
    val parts = host.split('.').map { it.toIntOrNull() }
    return host.endsWith(".ts.net") || (parts.size == 4 && parts[0] == 100 && parts[1] in 64..127)
}

/** Andata e ritorno in millisecondi, il migliore di tre tentativi; null se non risponde. */
private fun delayTo(host: String): Int? = (1..3).mapNotNull {
    runCatching {
        // il nome si risolve prima, per non contare anche il DNS
        val address = InetSocketAddress(host, PORT)
        Socket().use { s ->
            val from = System.nanoTime()
            s.connect(address, 3000)
            ((System.nanoTime() - from) / 1_000_000).toInt().coerceAtLeast(1)
        }
    }.getOrNull()
}.minOrNull()

private fun openTailscale(ctx: Context) {
    val app = ctx.packageManager.getLaunchIntentForPackage(TAILSCALE)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$TAILSCALE"))
    runCatching { ctx.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Per quale strada questo telefono raggiunge l'altro: rete di casa o Tailscale. */
@Composable
fun LinkCard() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val colors = MaterialTheme.colorScheme
    var host by remember { mutableStateOf("") }
    var ms by remember { mutableStateOf<Int?>(null) }
    var explain by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // l'indirizzo in uso cambia da solo quando si esce o si torna a casa
                val now = prefs(ctx).getString("host", "").orEmpty()
                if (now != host) ms = null
                host = now
                if (now.isNotEmpty()) ms = withContext(Dispatchers.IO) { delayTo(now) }
                delay(8000)
            }
        }
    }
    if (host.isEmpty()) return
    val tail = isTailscale(host)

    Surface(
        { explain = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh
    ) {
        Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).background(colors.primaryContainer, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center
            ) { Icon(if (tail) Icons.Outlined.VpnLock else Icons.Outlined.Home, null, tint = colors.onPrimaryContainer) }
            Column(Modifier.weight(1f)) {
                Text("Come sei collegato", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Text(if (tail) "Tailscale" else "Rete di casa", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    (if (tail) "Rete privata cifrata" else "Senza passare da Tailscale") + (ms?.let { " · ritardo $it ms" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
                )
            }
            Icon(Icons.Outlined.ChevronRight, "Spiegazione", tint = colors.onSurfaceVariant)
        }
    }

    if (explain) AlertDialog(
        onDismissRequest = { explain = false },
        icon = { Icon(if (tail) Icons.Outlined.VpnLock else Icons.Outlined.Home, null) },
        title = { Text(if (tail) "Collegato con Tailscale" else "Collegato dalla rete di casa") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Indirizzo in uso: $host" + (ms?.let { ", ritardo $it ms" } ?: ""))
                if (tail) {
                    Text("Di solito i due dispositivi si parlano direttamente. Se non ci riescono, i dati passano da un server di Tailscale (relay): restano cifrati e non può leggerli.")
                    Text("Per sapere quale dei due: apri Tailscale, tocca questo dispositivo e fai Ping. «Direct» è diretto, «DERP» o «relay» passa dal server.")
                } else Text("Stai usando l'indirizzo della rete locale. Fuori casa MLControl passa da solo a quello di Tailscale, se è salvato.")
            }
        },
        confirmButton = {
            if (tail) TextButton({ explain = false; openTailscale(ctx) }) { Text("Apri Tailscale") }
            else TextButton({ explain = false }) { Text("Ho capito") }
        },
        dismissButton = if (tail) ({ TextButton({ explain = false }) { Text("Chiudi") } }) else null
    )
}
