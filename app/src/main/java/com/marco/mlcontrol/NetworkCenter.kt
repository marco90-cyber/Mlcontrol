package com.marco.mlcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Network Center: collegamento, prove, dati della rete e disconnessioni. */
@Composable
fun NetworkPage(api: Api, info: JSONObject?) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var running by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("8.8.8.8") }
    val data = poll(api, "/api/net", 0) { problem = it }

    fun run(name: String, path: String) {
        running = name
        result = ""
        scope.launch {
            try {
                result = withContext(Dispatchers.IO) { api(path, true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                result = e.message ?: "Non riuscito"
            }
            running = ""
        }
    }

    val sections = remember(data) { data?.getJSONArray("sections")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty() }
    val address = sections.pairs("Indirizzi").toMap()
    val working = address["Internet"] == "Funziona"
    val broken = problem.isNotEmpty()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp),
        if (broken) colors.errorContainer else colors.primaryContainer, if (broken) colors.onErrorContainer else colors.onPrimaryContainer
    ) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (broken) Icons.Outlined.CloudOff else if (working) Icons.Outlined.Public else Icons.Outlined.PublicOff, null, Modifier.size(36.dp))
            Column {
                Text(
                    if (broken) "Telefono non raggiungibile" else if (data == null) "Collegamento…" else if (working) "Internet funziona" else "Internet non verificato",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                )
                Text(problem.ifEmpty { address["Collegamento"]?.let { "Collegato con: $it" } ?: "Leggo lo stato" }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    SignalCard(info)

    TitleCard("Prove di rete", Icons.Outlined.NetworkCheck) {
        val free = running.isEmpty()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ run("net", "/api/net/test") }, Modifier.weight(1f), enabled = free) { Text("Test Internet", maxLines = 1) }
            FilledTonalButton({ run("speed", "/api/net/speed") }, Modifier.weight(1f), enabled = free) { Text("Velocità", maxLines = 1) }
        }
        Text("Velocità scarica circa 10 MB sul telefono.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        OutlinedTextField(
            host, { host = it }, Modifier.fillMaxWidth(), label = { Text("Indirizzo per il ping") }, singleLine = true, shape = RoundedCornerShape(16.dp),
            trailingIcon = {
                TextButton({ run("ping", "/api/net/ping?host=" + URLEncoder.encode(host.trim(), "UTF-8")) }, enabled = free && host.isNotBlank()) { Text("Ping") }
            }
        )
        if (!free) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (result.isNotEmpty()) Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), colors.surfaceContainerLowest) {
            Text(result.trim(), Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }

    InfoGroups(JSONArray(sections))
    if (data != null) {
        Text("Disconnessioni", Modifier.padding(start = 24.dp, top = 14.dp, bottom = 2.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Timeline(remember(data) { data.getJSONArray("history").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.asReversed() })
    }
}
