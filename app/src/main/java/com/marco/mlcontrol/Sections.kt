package com.marco.mlcontrol

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Come si leggono i dati: dal telefono stesso o da quello controllato. */
typealias Api = (path: String, post: Boolean) -> String

private fun sectionIcon(title: String) = when {
    title.startsWith("Rete mobile") -> Icons.Outlined.SignalCellularAlt
    title == "Wi-Fi" -> Icons.Outlined.Wifi
    title == "Indirizzi" -> Icons.Outlined.Link
    title.startsWith("USB") -> Icons.Outlined.Usb
    title.startsWith("Traffico") -> Icons.Outlined.SwapVert
    title == "Telefono" -> Icons.Outlined.Smartphone
    title == "Batteria" -> Icons.Outlined.BatteryStd
    title == "Memoria" || title == "Spazio" || title == "Per tipo" -> Icons.Outlined.Storage
    title == "Rete" -> Icons.Outlined.Public
    title.startsWith("Utilizzo") -> Icons.Outlined.BarChart
    title.startsWith("App") -> Icons.Outlined.Android
    title.startsWith("File") -> Icons.Outlined.InsertDriveFile
    else -> Icons.Outlined.Info
}

/** Sezioni di righe nome-valore; i valori lunghi vanno sotto e si aprono toccandoli. */
@Composable
fun InfoGroups(sections: JSONArray) {
    for (i in 0 until sections.length()) {
        val s = sections.getJSONObject(i)
        val rows = s.getJSONArray("rows")
        TitleCard(s.getString("title"), sectionIcon(s.getString("title"))) {
            for (j in 0 until rows.length()) {
                val row = rows.getJSONArray(j)
                InfoRow(row.getString(0), row.getString(1))
            }
        }
    }
}

@Composable
private fun InfoRow(name: String, value: String) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (value.length <= 22 && name.length <= 34 && '\n' !in value) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = muted)
            Text(value, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
        }
    } else {
        var open by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().clickable { open = !open }) {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = muted)
            Text(value, fontWeight = FontWeight.Medium, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Legge [path] ogni [every] millisecondi finché la pagina è aperta e l'app è in primo piano. */
@Composable
fun poll(api: Api, path: String, tick: Int, every: Long = 5000, onError: (String) -> Unit): JSONObject? {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(tick) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { JSONObject(api(path, false)) } }
                    .onSuccess { data = it; onError("") }
                    .onFailure {
                        if (it is CancellationException) throw it
                        onError(it.message ?: "Telefono non raggiungibile")
                    }
                delay(every)
            }
        }
    }
    return data
}
