package com.marco.mlcontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import com.marco.mltheme.MLGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

/** Risposta di un MlServer che non ha ancora questa funzione. */
internal const val OLD_SERVER = "Non trovato"

@Composable
internal fun UpdateServerCard() = TitleCard("Aggiorna MlServer", Icons.Outlined.SystemUpdate) {
    Text("Questa pagina funziona con la versione nuova di MlServer: aggiornalo dalla categoria Aggiornamenti.")
}

private fun span(ms: Long): String {
    val min = (ms / 60000).coerceAtLeast(0)
    return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
}

/** Avvisi: corrente di casa, notifiche su questo telefono, cronologia e blackout passati. */
@Composable
fun AlertsPage(api: Api, tail: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Long?>(null) }
    var limit by remember { mutableIntStateOf(15) }
    // si rilegge tornando dalla richiesta di Android
    var free by remember { mutableStateOf(batteryFree(ctx)) }
    LaunchedEffect(Unit) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { free = batteryFree(ctx) } }
    val power = poll(api, "/api/power", tick) { problem = it }
    val log = poll(api, "/api/alerts", tick) {}

    fun send(path: String, done: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api(path, true) }
                note = done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.message ?: "Non riuscito"
            }
            tick++
        }
    }

    if (power == null) {
        if (problem == OLD_SERVER) UpdateServerCard()
        else if (problem.isEmpty()) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
        val kind = power.optString("kind")
        val dark = kind == "blackout"
        val plugged = power.getBoolean("plugged")
        val level = power.getInt("level")
        val since = power.optLong("since")
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp),
            if (dark) colors.errorContainer else if (plugged) colors.primaryContainer else colors.surfaceContainerHigh,
            if (dark) colors.onErrorContainer else if (plugged) colors.onPrimaryContainer else colors.onSurface
        ) {
            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (plugged) Icons.Outlined.Power else Icons.Outlined.PowerOff, null, Modifier.size(40.dp))
                Column {
                    Text(
                        if (dark) "Blackout in corso" else if (plugged) "La corrente c'è" else "Caricatore scollegato",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                    )
                    val away = if (since > 0 && !plugged) "Da ${span(System.currentTimeMillis() - since)} · " else ""
                    Text(away + "batteria del server $level%", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    val running = ClientService.running.value
    MLGroup("Notifiche") { NotifySwitch("Ricevi gli avvisi", "Arrivano subito; quelli urgenti suonano anche in silenzioso") }
    if (running) TitleCard("Ricezione", Icons.Outlined.NotificationsActive) {
        val trouble = ClientService.problem.value
        val contact = ClientService.contact.longValue
        val hour = remember { SimpleDateFormat("HH:mm", Locale.ITALY) }
        Text(
            trouble.ifEmpty { if (contact == 0L) "Collegamento in corso…" else "In ascolto, ultima risposta alle ${hour.format(Date(contact))}" },
            color = if (trouble.isEmpty()) colors.onSurface else colors.error
        )
        if (!free) {
            Text("Android può addormentare la ricezione: togli il risparmio energetico per MLControl.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Button({ askBattery(ctx) }, Modifier.fillMaxWidth()) { Text("Togli il limite") }
        }
        if (tail.isEmpty()) Text(
            "Manca l'indirizzo Tailscale: senza, gli avvisi non arrivano fuori casa né durante un blackout. Si aggiunge modificando il telefono.",
            style = MaterialTheme.typography.bodyMedium, color = colors.error
        )
        if (power != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton({ send("/api/alerts/test", "Avviso di prova inviato") }, Modifier.weight(1f)) { Text("Prova") }
            FilledTonalButton({ send("/api/alerts/test?urgent=1", "Avviso urgente inviato") }, Modifier.weight(1f)) { Text("Prova urgente", maxLines = 1) }
        }
        if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }

    val alerts = remember(log) { log?.getJSONArray("alerts")?.objects().orEmpty().asReversed() }
    val time = remember { SimpleDateFormat("d MMM HH:mm", Locale.ITALY) }
    if (log != null) TitleCard("Cronologia", Icons.Outlined.History) {
        if (alerts.isEmpty()) Text("Ancora nessun avviso", color = colors.onSurfaceVariant)
        alerts.take(limit).forEach { a ->
            val urgent = a.optBoolean("urgent")
            val photo = a.optLong("photo").takeIf { it > 0 }
            val text = a.getString("text")
            Row(
                Modifier.fillMaxWidth().then(if (photo != null) Modifier.clickable { viewing = photo } else Modifier).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(36.dp).background(if (urgent) colors.errorContainer else colors.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) { Icon(logIcon(text), null, Modifier.size(18.dp), tint = if (urgent) colors.onErrorContainer else colors.onSecondaryContainer) }
                Column(Modifier.weight(1f)) {
                    Text(text)
                    Text(time.format(Date(a.getLong("time"))), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (photo != null) Icon(Icons.Outlined.Image, "Vedi la foto", tint = colors.primary)
            }
        }
        if (alerts.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ clearing = true }) { Text("Cancella tutti", color = colors.error) }
            if (alerts.size > limit) TextButton({ limit += 20 }) { Text("Mostra altri") }
        }
    }

    val outages = power?.optJSONArray("outages")?.objects().orEmpty().asReversed()
    if (outages.isNotEmpty()) TitleCard("Blackout passati", Icons.Outlined.PowerOff) {
        outages.take(10).forEach { o ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(time.format(Date(o.getLong("start"))))
                    Text("Batteria dal ${o.getInt("before")}% al ${o.getInt("after")}%", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(span(o.getLong("end") - o.getLong("start")), style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Cancellare gli avvisi?") },
        text = { Text("Si cancella la cronologia sul telefono controllato. Non si può annullare.") },
        confirmButton = { TextButton({ clearing = false; send("/api/alerts/clear", "Cronologia cancellata") }) { Text("Cancella", color = colors.error) } },
        dismissButton = { TextButton({ clearing = false }) { Text("Annulla") } }
    )
    viewing?.let { id -> GuardViewer(id, alerts.mapNotNull { a -> a.optLong("photo").takeIf { it > 0 } }, { viewing = it }) { viewing = null } }
}
