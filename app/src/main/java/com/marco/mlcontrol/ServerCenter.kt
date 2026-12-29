package com.marco.mlcontrol

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val WRONG_KEY = "Chiave errata"

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

/** Le righe nome-valore di una sezione, o vuoto se il server non la manda. */
fun List<JSONObject>.pairs(title: String): List<Pair<String, String>> =
    firstOrNull { it.getString("title") == title }?.getJSONArray("rows")?.let { rows ->
        (0 until rows.length()).map { rows.getJSONArray(it).let { r -> r.getString(0) to r.getString(1) } }
    }.orEmpty()

private fun stateIcon(name: String) = when {
    name == "Versione" -> Icons.Outlined.NewReleases
    name == "Porta" -> Icons.Outlined.SettingsEthernet
    name.startsWith("Avvio") -> Icons.Outlined.RestartAlt
    name.startsWith("Memoria") -> Icons.Outlined.Memory
    else -> Icons.Outlined.Info
}

private fun permissionIcon(name: String) = when {
    name.startsWith("Posizione") -> Icons.Outlined.LocationOn
    name == "Fotocamera" -> Icons.Outlined.PhotoCamera
    name == "Microfono" -> Icons.Outlined.Mic
    name == "File" -> Icons.Outlined.Folder
    name.startsWith("Utilizzo") -> Icons.Outlined.BarChart
    name.startsWith("Aggiornamento") -> Icons.Outlined.SystemUpdate
    else -> Icons.Outlined.Key
}

internal fun logIcon(text: String) = when {
    text == WRONG_KEY -> Icons.Outlined.GppMaybe
    text == "Collegato" -> Icons.Outlined.Login
    text.startsWith("Scaricato") -> Icons.Outlined.Download
    text.startsWith("Caricato") -> Icons.Outlined.Upload
    text.startsWith("Eliminato") -> Icons.Outlined.Delete
    text.startsWith("Spostato") -> Icons.Outlined.DriveFileMove
    text.startsWith("Nuova cartella") -> Icons.Outlined.CreateNewFolder
    "fotocamera" in text -> Icons.Outlined.PhotoCamera
    "microfono" in text -> Icons.Outlined.Mic
    "schermo" in text.lowercase() -> Icons.Outlined.Smartphone
    text.startsWith("Conness") || text.startsWith("Rete") || text.startsWith("Internet") -> Icons.Outlined.Wifi
    text.startsWith("Blackout") -> Icons.Outlined.PowerOff
    text.startsWith("Corrente") || text.startsWith("Caricatore") -> Icons.Outlined.Power
    "utomazione" in text -> Icons.Outlined.AutoAwesome
    text.startsWith("Batteria") -> Icons.Outlined.BatteryStd
    text.startsWith("Sorveglianza") -> Icons.Outlined.Shield
    "avvi" in text.lowercase() -> Icons.Outlined.RestartAlt
    "app" in text.lowercase().split(' ', '\'') -> Icons.Outlined.Android
    else -> Icons.Outlined.History
}

/** Server Center: stato, permessi, avvisi e registri del telefono controllato. */
@Composable
fun CenterPage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    // scelte appena toccate: l'interruttore si muove subito, senza aspettare la risposta
    val touched = remember { mutableStateMapOf<String, Boolean>() }
    val data = poll(api, "/api/server", tick) { problem = it }

    fun send(path: String, post: Boolean, failed: () -> Unit = {}, done: (String) -> Unit) {
        scope.launch {
            try {
                done(withContext(Dispatchers.IO) { api(path, post) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed()
                note = e.message ?: "Non riuscito"
            }
        }
    }
    LaunchedEffect(restarting) {
        if (!restarting) return@LaunchedEffect
        // il servizio si spegne e riparte: dopo qualche secondo si ricontrolla
        delay(4000)
        tick++
        for (i in 1..8) {
            delay(2500)
            if (problem.isEmpty()) break
            tick++
        }
        restarting = false
    }
    LaunchedEffect(note) {
        if (note.isNotEmpty()) { delay(5000); note = "" }
    }

    val sections = remember(data) { data?.getJSONArray("sections")?.objects().orEmpty() }
    val state = sections.pairs("Stato del server")
    val permissions = sections.pairs("Permessi")
    val colors = MaterialTheme.colorScheme

    // stato e azioni
    val broken = problem.isNotEmpty() && !restarting
    val box = if (broken) colors.errorContainer else colors.primaryContainer
    val ink = if (broken) colors.onErrorContainer else colors.onPrimaryContainer
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp), box, ink) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).background(ink.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                    if (restarting || (data == null && !broken)) CircularProgressIndicator(Modifier.size(28.dp), color = ink, strokeWidth = 3.dp)
                    else Icon(if (broken) Icons.Outlined.CloudOff else Icons.Outlined.Dns, null, Modifier.size(28.dp))
                }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(
                        when {
                            restarting -> "Riavvio in corso…"
                            broken -> "Server non raggiungibile"
                            data == null -> "Collegamento…"
                            else -> "Server " + (state.firstOrNull { it.first == "Servizio" }?.second ?: "attivo").lowercase()
                        },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                    )
                    val up = state.firstOrNull { it.first == "Acceso da" }?.second
                    Text(
                        when {
                            note.isNotEmpty() -> note
                            restarting -> "Torna tra pochi secondi"
                            broken -> problem
                            up != null -> "Acceso da $up"
                            else -> "Leggo lo stato"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ asking = true }, Modifier.weight(1f), enabled = data != null && !restarting) {
                    Icon(Icons.Outlined.RestartAlt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Riavvia")
                }
                FilledTonalButton({
                    note = "Preparo il rapporto…"
                    send("/api/server/report", false) { report ->
                        note = ""
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                        ctx.startActivity(Intent.createChooser(share, "Rapporto MlServer"))
                    }
                }, Modifier.weight(1f), enabled = data != null && !restarting) {
                    Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Rapporto")
                }
            }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        icon = { Icon(Icons.Outlined.RestartAlt, null) },
        title = { Text("Riavviare il server?") },
        text = { Text("Si riavvia solo MlServer, non il telefono. Per qualche secondo non sarà raggiungibile.") },
        confirmButton = {
            TextButton({
                asking = false
                restarting = true
                send("/api/server/restart", true, { restarting = false }) {}
            }) { Text("Riavvia") }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Annulla") } }
    )
    val d = data ?: return

    val access = remember(d) { d.getJSONArray("access").objects().asReversed() }
    val events = remember(d) { d.getJSONArray("events").objects().asReversed() }
    var showAccess by remember { mutableStateOf(false) }
    val wrong = remember(d) {
        val day = System.currentTimeMillis() - DateUtils.DAY_IN_MILLIS
        access.count { it.getString("text") == WRONG_KEY && it.getLong("time") > day }
    }
    if (wrong > 0) Notice(
        Icons.Outlined.GppMaybe, if (wrong == 1) "Un tentativo con chiave errata" else "$wrong tentativi con chiave errata",
        "Nelle ultime 24 ore: li trovi in Accessi"
    )

    // numeri del server, due per riga
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.filter { it.first != "Servizio" && it.first != "Acceso da" }.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (name, value) ->
                    Surface(Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(24.dp), colors.surfaceContainerHigh) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(stateIcon(name), null, Modifier.size(20.dp), tint = colors.primary)
                            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    if (permissions.isNotEmpty()) {
        val missing = permissions.filter { it.second != "Sì" }
        MLGroup("Permessi · ${permissions.size - missing.size} di ${permissions.size}") {
            // prima quelli che mancano
            (missing + permissions.filter { it.second == "Sì" }).forEach { (name, value) ->
                val ok = value == "Sì"
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(permissionIcon(name), null, tint = if (ok) colors.onSurfaceVariant else colors.error)
                    Column(Modifier.weight(1f)) {
                        Text(name)
                        if (!ok) Text("Da concedere in MlServer, sul telefono", style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                    Icon(
                        if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, if (ok) "Concesso" else "Manca",
                        tint = if (ok) colors.primary else colors.error
                    )
                }
            }
        }
    }

    MLGroup("Avvisi automatici") {
        d.getJSONArray("alerts").objects().forEach { a ->
            val id = a.getString("id")
            MLSwitchRow(a.getString("name"), "", touched[id] ?: a.getBoolean("on")) { on ->
                touched[id] = on
                send("/api/server/alert?id=$id&on=${if (on) 1 else 0}", true, { touched.remove(id) }) {}
            }
        }
    }

    // sezioni aggiunte in futuro da MlServer: si mostrano comunque
    val others = sections.filter { it.getString("title") !in setOf("Stato del server", "Permessi") }
    if (others.isNotEmpty()) InfoGroups(JSONArray(others))

    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        listOf("Eventi", "Accessi").forEachIndexed { i, name ->
            SegmentedButton(showAccess == (i == 1), { showAccess = i == 1 }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(name) }
        }
    }
    key(showAccess) { Timeline(if (showAccess) access else events) }
}

@Composable
private fun Notice(icon: ImageVector, title: String, text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(24.dp),
        colors.errorContainer, colors.onErrorContainer
    ) {
        Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null)
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Registro diviso per giorno, dal più recente; dieci voci alla volta. */
@Composable
fun Timeline(log: List<JSONObject>, first: Int = 10) {
    val colors = MaterialTheme.colorScheme
    var limit by remember { mutableIntStateOf(first) }
    val hour = remember { SimpleDateFormat("HH:mm", Locale.ITALY) }
    val day = remember { SimpleDateFormat("EEEE d MMMM", Locale.ITALY) }
    fun dayName(time: Long) = when {
        DateUtils.isToday(time) -> "Oggi"
        DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) -> "Ieri"
        else -> day.format(Date(time)).replaceFirstChar { it.uppercase() }
    }
    if (log.isEmpty()) MLGroup("Registro") { Text("Ancora niente", Modifier.fillMaxWidth().padding(20.dp)) }
    log.take(limit).groupBy { dayName(it.getLong("time")) }.forEach { (name, entries) ->
        MLGroup(name) {
            entries.forEach { e ->
                val text = e.getString("text")
                val bad = text == WRONG_KEY
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(36.dp).background(if (bad) colors.errorContainer else colors.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(logIcon(text), null, Modifier.size(18.dp), tint = if (bad) colors.onErrorContainer else colors.onSecondaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        val ip = e.optString("ip")
                        if (ip.isNotEmpty()) Text(ip, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(hour.format(Date(e.getLong("time"))), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    if (log.size > limit) TextButton({ limit += 20 }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Mostra altri") }
}
