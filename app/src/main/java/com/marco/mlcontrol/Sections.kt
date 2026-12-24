package com.marco.mlcontrol

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Come si leggono i dati: dal telefono stesso o da quello controllato. */
typealias Api = (path: String, post: Boolean) -> String

@Composable
fun InfoGroups(sections: JSONArray) {
    for (i in 0 until sections.length()) {
        val s = sections.getJSONObject(i)
        val rows = s.getJSONArray("rows")
        MLGroup(s.getString("title")) {
            for (j in 0 until rows.length()) {
                val row = rows.getJSONArray(j)
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Text(row.getString(0), style = MaterialTheme.typography.labelMedium)
                    Text(row.getString(1))
                }
            }
        }
    }
}

@Composable
fun JournalGroup(title: String, log: JSONArray) {
    val format = remember { SimpleDateFormat("dd/MM HH:mm", Locale.ITALY) }
    MLGroup(title) {
        if (log.length() == 0) Text("Ancora niente", Modifier.fillMaxWidth().padding(20.dp))
        for (i in log.length() - 1 downTo maxOf(0, log.length() - 15)) {
            val e = log.getJSONObject(i)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(format.format(Date(e.getLong("time"))), style = MaterialTheme.typography.labelMedium)
                Text(e.getString("text"))
            }
        }
    }
}

/** Legge [path] ogni cinque secondi finché la pagina è aperta. */
@Composable
private fun poll(api: Api, path: String, tick: Int, onError: (String) -> Unit): JSONObject? {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(tick) {
        while (true) {
            runCatching { withContext(Dispatchers.IO) { JSONObject(api(path, false)) } }
                .onSuccess { data = it; onError("") }
                .onFailure { onError(it.message ?: "Telefono non raggiungibile") }
            delay(5000)
        }
    }
    return data
}

@Composable
fun NetworkPage(api: Api) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("8.8.8.8") }
    val data = poll(api, "/api/net", 0) { problem = it }

    fun run(path: String) {
        busy = true
        result = "Attendi…"
        scope.launch {
            result = runCatching { withContext(Dispatchers.IO) { api(path, true) } }.getOrElse { it.message ?: "Non riuscito" }
            busy = false
        }
    }

    if (problem.isNotEmpty()) Text(problem, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error)
    HeroCard {
        Text("Prove di rete", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text("Indirizzo per il ping") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ run("/api/net/ping?host=" + URLEncoder.encode(host.trim(), "UTF-8")) }, enabled = !busy) { Text("Ping") }
            OutlinedButton({ run("/api/net/test") }, enabled = !busy) { Text("Test Internet") }
        }
        OutlinedButton({ run("/api/net/speed") }, enabled = !busy) { Text("Velocità (usa circa 10 MB)") }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
    }
    data?.let {
        InfoGroups(it.getJSONArray("sections"))
        JournalGroup("Cronologia disconnessioni", it.getJSONArray("history"))
    }
}

@Composable
fun CenterPage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    val data = poll(api, "/api/server", tick) { problem = it }

    fun send(path: String, post: Boolean, done: (String) -> Unit) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api(path, post) } }
                .onSuccess { done(it); tick++ }
                .onFailure { note = it.message ?: "Non riuscito" }
        }
    }

    if (problem.isNotEmpty()) Text(problem, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error)
    MLGroup("Servizio e diagnostica") {
        MLNavRow("Riavvia il servizio", note.ifEmpty { "Solo MLControl, il telefono non si riavvia" }) {
            send("/api/server/restart", true) { note = it }
        }
        MLNavRow("Condividi il rapporto", "Stato, rete, eventi e disconnessioni") {
            send("/api/server/report", false) { report ->
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                ctx.startActivity(Intent.createChooser(share, "Rapporto MLControl"))
            }
        }
    }
    data?.let { d ->
        InfoGroups(d.getJSONArray("sections"))
        val alerts = d.getJSONArray("alerts")
        MLGroup("Avvisi automatici") {
            for (i in 0 until alerts.length()) {
                val a = alerts.getJSONObject(i)
                MLSwitchRow(a.getString("name"), "", a.getBoolean("on")) { on ->
                    send("/api/server/alert?id=${a.getString("id")}&on=${if (on) 1 else 0}", true) {}
                }
            }
        }
        JournalGroup("Registro eventi", d.getJSONArray("events"))
        MLGroup("Attività e accessi") { LogRows(d.getJSONArray("access")) }
    }
}
