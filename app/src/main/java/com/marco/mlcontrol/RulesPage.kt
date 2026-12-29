package com.marco.mlcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

private fun rule(event: String, name: String, actions: List<Pair<String, String>>, value: Int = 0, from: String = "", to: String = "") =
    JSONObject().put("event", event).put("name", name).put("value", value).put("from", from).put("to", to).put("days", "1234567").put("pause", 5)
        .put("actions", JSONArray(actions.map { JSONObject().put("cmd", it.first).put("name", it.second) }))

/** Esempi pronti: aprono l'editor già compilato, si salvano solo confermando. */
private fun examples() = listOf(
    rule("blackout", "Luce di emergenza di notte", listOf("torch?on=1" to "Torcia accesa"), from = "18:00", to = "07:00"),
    rule("power_back", "Spegni la luce di emergenza", listOf("torch?on=0" to "Torcia spenta")),
    rule("motion", "Movimento urgente di notte", listOf("notify?strong=1&text=" + enc("Movimento in casa") to "Notifica urgente: Movimento in casa"), from = "23:00", to = "07:00"),
    rule("battery_low", "Server quasi scarico", listOf("notify?strong=1&text=" + enc("Il server si sta scaricando") to "Notifica urgente: Il server si sta scaricando"), 15)
)

/** Automazioni: le regole salvate su MlServer, che le esegue da solo. */
@Composable
fun RulesPage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    var saveError by remember { mutableStateOf("") }
    val data = poll(api, "/api/rules", tick) { problem = it }

    fun work(ok: String, failed: (String) -> Unit = { note = it }, done: () -> Unit = {}, block: () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                note = ok
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e.message ?: "Non riuscito")
            }
            tick++
        }
    }

    if (data == null) {
        if (problem == OLD_SERVER) UpdateServerCard()
        else if (problem.isEmpty()) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val events = data.getJSONArray("events").objects()
    val rules = data.getJSONArray("rules").objects()

    HeroCard {
        Text("Se succede questo, fai quello", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("Le regole girano su MlServer, anche con questa app chiusa.")
        Button({ saveError = ""; editing = JSONObject() }) {
            Icon(Icons.Outlined.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Nuova regola")
        }
    }
    if (note.isNotEmpty()) Text(note, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = colors.onSurfaceVariant)

    rules.forEach { r ->
        val id = r.getLong("id")
        val event = events.firstOrNull { it.getString("id") == r.getString("event") }
        TitleCard(r.getString("name"), Icons.Outlined.AutoAwesome) {
            val unit = event?.optString("unit").orEmpty()
            Text("Se: " + (event?.getString("name") ?: r.getString("event")) + if (unit.isEmpty()) "" else " ${r.getInt("value")} $unit")
            Text("Allora: " + r.getJSONArray("actions").objects().joinToString(", ") { it.getString("name") })
            val hours = if (r.optString("from").isEmpty()) "" else ", dalle ${r.getString("from")} alle ${r.getString("to")}"
            Text(daysText(r.getString("days")) + hours, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(r.getBoolean("on"), { on -> work("") { api("/api/rules/set?id=$id&on=" + if (on) 1 else 0, true) } })
                Spacer(Modifier.weight(1f))
                IconButton({ work("Azioni di «${r.getString("name")}» avviate") { api("/api/rules/run?id=$id", true) } }) { Icon(Icons.Outlined.PlayArrow, "Prova ora") }
                IconButton({ saveError = ""; editing = r }) { Icon(Icons.Outlined.Edit, "Modifica") }
                IconButton({ deleting = r }) { Icon(Icons.Outlined.Delete, "Elimina") }
            }
        }
    }

    val ready = remember { examples() }
    val missing = ready.filter { e -> rules.none { it.getString("name") == e.getString("name") } }
    if (missing.isNotEmpty()) TitleCard("Esempi pronti", Icons.Outlined.Lightbulb) {
        Text("Toccane uno per aprirlo e modificarlo prima di salvare.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        missing.forEach { e -> OutlinedButton({ saveError = ""; editing = e }, Modifier.fillMaxWidth()) { Text(e.getString("name")) } }
    }

    editing?.let { e ->
        RuleDialog(e, events, data.getJSONArray("actions").objects(), saveError, { editing = null }) { new ->
            work("Regola salvata", { saveError = it }, { editing = null }) { post(ctx, "/api/rules/save", new.toString()) }
        }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminare la regola?") },
            text = { Text("«${r.getString("name")}» si cancella da MlServer.") },
            confirmButton = {
                TextButton({
                    deleting = null
                    work("Regola eliminata") { api("/api/rules/delete?id=${r.getLong("id")}", true) }
                }) { Text("Elimina", color = colors.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Annulla") } }
        )
    }
}

/** Pulsante che apre un elenco e mostra la voce scelta. */
@Composable
private fun Choice(shown: String, items: List<String>, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Text(shown, Modifier.weight(1f))
            Icon(Icons.Outlined.ArrowDropDown, null)
        }
        DropdownMenu(open, { open = false }) {
            items.forEachIndexed { i, name -> DropdownMenuItem({ Text(name) }, { open = false; pick(i) }) }
        }
    }
}

/** Ora scritta a mano: diventa "HH:MM", o vuota se non è valida. */
private fun hour(text: String): String {
    val match = Regex("(\\d{1,2})[:.]?(\\d{2})").matchEntire(text.trim()) ?: return ""
    val (h, m) = match.destructured
    return if (h.toInt() > 23 || m.toInt() > 59) "" else String.format(Locale.ROOT, "%02d:%02d", h.toInt(), m.toInt())
}

@Composable
private fun RuleDialog(
    given: JSONObject, events: List<JSONObject>, actions: List<JSONObject>, error: String, close: () -> Unit, save: (JSONObject) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var name by remember { mutableStateOf(given.optString("name")) }
    var event by remember { mutableStateOf(events.firstOrNull { it.getString("id") == given.optString("event") } ?: events[0]) }
    var value by remember { mutableIntStateOf(given.optInt("value", event.getInt("start"))) }
    var chosen by remember {
        mutableStateOf(given.optJSONArray("actions")?.objects().orEmpty().map { it.getString("cmd") to it.getString("name") })
    }
    var limited by remember { mutableStateOf(given.optString("from").isNotEmpty()) }
    var from by remember { mutableStateOf(given.optString("from").ifEmpty { "22:00" }) }
    var to by remember { mutableStateOf(given.optString("to").ifEmpty { "07:00" }) }
    var days by remember { mutableStateOf(given.optString("days").ifEmpty { "1234567" }) }
    var pause by remember { mutableIntStateOf(given.optInt("pause", 5)) }
    // azione che aspetta un testo o un livello prima di essere aggiunta
    var adding by remember { mutableStateOf<JSONObject?>(null) }
    var text by remember { mutableStateOf("") }
    var level by remember { mutableFloatStateOf(50f) }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (given.has("id")) "Modifica regola" else "Nuova regola") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Se…", style = MaterialTheme.typography.titleMedium, color = colors.primary)
                Choice(event.getString("name"), events.map { it.getString("name") }) { event = events[it]; value = event.getInt("start") }
                val unit = event.getString("unit")
                if (unit.isNotEmpty()) {
                    Text("Soglia: $value $unit")
                    Slider(
                        value.toFloat(), { value = it.roundToInt() },
                        valueRange = event.getInt("min").toFloat()..event.getInt("max").toFloat()
                    )
                }

                Text("Allora…", style = MaterialTheme.typography.titleMedium, color = colors.primary)
                chosen.forEachIndexed { i, (_, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. $label", Modifier.weight(1f))
                        IconButton({ chosen = chosen.filterIndexed { at, _ -> at != i } }) { Icon(Icons.Outlined.Close, "Togli") }
                    }
                }
                val wait = adding
                if (wait != null) {
                    val label = wait.getString("name")
                    val cmd = wait.getString("cmd")
                    if (wait.getString("needs") == "text") {
                        OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("$label: testo") }, shape = RoundedCornerShape(16.dp))
                    } else {
                        Text("$label: ${level.roundToInt()}%")
                        Slider(level, { level = it }, valueRange = 0f..100f)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ adding = null }) { Text("Annulla") }
                        FilledTonalButton({
                            chosen = chosen + if (wait.getString("needs") == "text") (cmd + enc(text.trim())) to "$label: ${text.trim()}"
                            else (cmd + level.roundToInt()) to "$label ${level.roundToInt()}%"
                            adding = null
                        }, enabled = wait.getString("needs") != "text" || text.isNotBlank()) { Text("Aggiungi") }
                    }
                } else if (chosen.size < 6) Choice("Aggiungi un'azione", actions.map { it.getString("name") }) {
                    val a = actions[it]
                    if (a.getString("needs").isEmpty()) chosen = chosen + (a.getString("cmd") to a.getString("name"))
                    else {
                        text = ""
                        adding = a
                    }
                }

                Text("Quando", style = MaterialTheme.typography.titleMedium, color = colors.primary)
                DayPicker(days) { days = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Solo in una fascia oraria", Modifier.weight(1f))
                    Switch(limited, { limited = it })
                }
                if (limited) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(from, { from = it.take(5) }, Modifier.weight(1f), label = { Text("Dalle") }, isError = hour(from).isEmpty(), singleLine = true)
                    OutlinedTextField(to, { to = it.take(5) }, Modifier.weight(1f), label = { Text("Alle") }, isError = hour(to).isEmpty(), singleLine = true)
                }
                Text("Pausa minima prima di ripartire", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1 min", 5 to "5 min", 30 to "30 min", 120 to "2 h").forEach { (minutes, label) ->
                        FilterChip(pause == minutes, { pause = minutes }, { Text(label, maxLines = 1) }, shape = CircleShape)
                    }
                }
                OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Nome (facoltativo)") }, singleLine = true, shape = RoundedCornerShape(16.dp))
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (error.isNotEmpty()) Text(error, color = colors.error)
                Row {
                    TextButton(close) { Text("Annulla") }
                    TextButton({
                        save(JSONObject().put("event", event.getString("id")).put("value", value).put("name", name)
                            .put("from", if (limited) hour(from) else "").put("to", if (limited) hour(to) else "")
                            .put("days", days).put("pause", pause).put("on", given.optBoolean("on", true))
                            .put("actions", JSONArray(chosen.map { JSONObject().put("cmd", it.first).put("name", it.second) }))
                            .apply { if (given.has("id")) put("id", given.getLong("id")) })
                    }, enabled = chosen.isNotEmpty() && adding == null && days.isNotEmpty() && (!limited || (hour(from).isNotEmpty() && hour(to).isNotEmpty() && hour(from) != hour(to)))) { Text("Salva") }
                }
            }
        }
    )
}
