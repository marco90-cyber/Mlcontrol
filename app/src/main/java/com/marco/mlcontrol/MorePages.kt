package com.marco.mlcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Aggiornamenti: MlServer sul telefono controllato e questa app. */
@Composable
fun UpdatePage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf("") }
    var started by remember { mutableStateOf(false) }
    val state = poll(api, "/api/cmd/update", 0, 3000) { problem = it }
    val message = state?.optString("message").orEmpty()
    val working = started && (message.startsWith("Scarico") || message.startsWith("Controllo") || message.startsWith("Installo") || problem.isNotEmpty())

    TitleCard("MlServer sull'altro telefono", Icons.Outlined.Dns) {
        Text(state?.let { "Versione ${it.optString("version")}" } ?: "Leggo la versione…", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            when {
                refused.isNotEmpty() -> refused
                problem.isNotEmpty() && started -> "Il telefono si sta riavviando con la nuova versione…"
                problem.isNotEmpty() -> problem
                message.isNotEmpty() -> message
                else -> "Scarica e installa l'ultima versione senza toccare l'altro telefono."
            }, color = if (refused.isNotEmpty() || (problem.isNotEmpty() && !started)) colors.error else colors.onSurfaceVariant
        )
        if (working) {
            val percent = Regex("(\\d{1,3})\\s?%").find(message)?.groupValues?.get(1)?.toFloatOrNull()
            if (percent != null) LinearProgressIndicator({ (percent / 100).coerceIn(0f, 1f) }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Button({
            started = true
            refused = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { api("/api/cmd/update", true) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    started = false
                    refused = e.message ?: "Comando non riuscito"
                }
            }
        }, Modifier.fillMaxWidth(), enabled = state != null && !working) { Text("Aggiorna MlServer") }
    }
    TitleCard("MLControl su questo telefono", Icons.Outlined.Smartphone) {
        Text("Versione ${AppUpdate.installedName(ctx)}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        FilledTonalButton({ AppUpdate.open(ctx) }, Modifier.fillMaxWidth()) { Text("Cerca aggiornamenti") }
    }
}

/** Posizione, avvisi e tutti i dati del telefono controllato. */
@Composable
fun DetailsPage(data: JSONObject?, open: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (data == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(24.dp))
        return
    }
    val sections = remember(data) { data.optJSONArray("sections")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty() }
    val place = sections.pairs("Posizione").toMap()
    val map = data.optString("map")
    TitleCard("Posizione", Icons.Outlined.LocationOn) {
        Text(place["Coordinate"] ?: place["Stato"] ?: "Non disponibile", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        val detail = listOfNotNull(place["Precisione"]?.let { "Precisione $it" }, place["Rilevata"]?.let { "rilevata $it" }).joinToString(" · ")
        if (detail.isNotEmpty()) Text(detail, color = colors.onSurfaceVariant)
        Button({ open(map) }, Modifier.fillMaxWidth(), enabled = map.isNotEmpty()) {
            Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Apri la mappa")
        }
    }
    MLGroup("Avvisi") { NotifySwitch("Ricevi gli avvisi", "Notifiche dal telefono controllato") }
    val alerts = remember(data) { data.optJSONArray("alerts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty().asReversed() }
    if (alerts.isNotEmpty()) Timeline(alerts, 5)
    InfoGroups(JSONArray(sections.filter { it.getString("title") != "Posizione" }))
}
