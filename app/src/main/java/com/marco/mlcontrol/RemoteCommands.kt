package com.marco.mlcontrol

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

internal fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

/** Testo lungo mandato nel corpo della richiesta. */
internal fun post(ctx: Context, path: String, body: String): String {
    val bytes = body.toByteArray()
    val c = openServer(ctx, path, post = true) {
        it.doOutput = true
        it.setFixedLengthStreamingMode(bytes.size)
    }
    try {
        c.outputStream.use { it.write(bytes) }
        if (c.responseCode != 200) error(c.errorStream?.bufferedReader()?.readText() ?: "Errore ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

/** Riquadro con icona e titolo, usato in tutte le categorie. */
@Composable
fun TitleCard(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(28.dp),
        MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}

/** Comando veloce; [on] lo colora quando è attivo. */
@Composable
private fun RowScope.Quick(label: String, icon: ImageVector, on: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(24.dp),
        color = if (on) colors.primary else colors.secondaryContainer, contentColor = if (on) colors.onPrimary else colors.onSecondaryContainer
    ) {
        Column(
            Modifier.heightIn(min = 96.dp).padding(horizontal = 8.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
        ) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun QuickRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 16.dp, vertical = 5.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp), content = content
)

@Composable
private fun Need(text: String, open: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(open) { Text("Apri permesso") }
    }
}

fun lightName(lux: Double) = when {
    lux < 1 -> "Buio"
    lux < 50 -> "Luce fioca"
    lux < 300 -> "Luce da interni"
    lux < 1000 -> "Stanza luminosa"
    lux < 10000 -> "Luce del giorno"
    else -> "Sole"
}

@Composable
fun CommandsPage(api: Api) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val state = poll(api, "/api/cmd/state", tick) { problem = it }

    fun work(ok: String, block: () -> String) {
        scope.launch {
            try {
                val answer = withContext(Dispatchers.IO) { block() }
                bad = false
                note = ok.ifEmpty { answer.takeIf { it != "ok" }.orEmpty() }
                tick++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                bad = true
                note = e.message ?: "Comando non riuscito"
                tick++
            }
        }
    }
    fun send(path: String, ok: String = "") = work(ok) { api("/api/cmd/$path", true) }
    LaunchedEffect(note) { if (note.isNotEmpty()) { delay(5000); note = "" } }

    val colors = MaterialTheme.colorScheme
    val message = note.ifEmpty { problem }
    AnimatedVisibility(message.isNotEmpty()) {
        val red = bad || note.isEmpty()
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), RoundedCornerShape(20.dp),
            if (red) colors.errorContainer else colors.tertiaryContainer, if (red) colors.onErrorContainer else colors.onTertiaryContainer
        ) { Text(message, Modifier.padding(16.dp)) }
    }

    val torch = state?.optBoolean("torch") == true
    // le funzioni nuove ci sono solo con un MlServer aggiornato
    val updated = state?.has("ringer") == true
    val dnd = state?.optBoolean("dnd") == true
    val policy = state?.optBoolean("policy") == true
    QuickRow {
        Quick("Fai suonare", Icons.Outlined.NotificationsActive) { work("Il telefono suona") { api("/api/ring", true) } }
        Quick("Ferma suono", Icons.Outlined.NotificationsOff) { work("") { api("/api/stop", true) } }
        Quick("Vibra", Icons.Outlined.Vibration) { send("vibrate", "Il telefono vibra") }
    }
    QuickRow {
        Quick("Torcia", if (torch) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff, torch) { send("torch?on=" + if (torch) 0 else 1) }
        Quick("Accendi schermo", Icons.Outlined.LightMode) { work("Schermo acceso") { api("/api/screen/wake", true).let { "ok" } } }
        if (updated) Quick("Non disturbare", Icons.Outlined.DoNotDisturbOn, dnd) { send("dnd?on=" + if (dnd) 0 else 1) }
        else Quick("Spegni schermo", Icons.Outlined.Bedtime) { work("Schermo spento") { api("/api/screen/key?k=lock", true) } }
    }
    val s = state ?: return
    if (!updated) TitleCard("Aggiorna MlServer", Icons.Outlined.SystemUpdate) {
        Text("Musica, luminosità, link, appunti e comandi programmati arrivano aggiornando MlServer sul telefono, dalla categoria Aggiornamenti.")
    }

    TitleCard("Suoni", Icons.Outlined.VolumeUp) {
        if (updated) {
            val ringer = s.optString("ringer")
            val modes = listOf("normal" to "Suona", "vibrate" to "Vibra", "silent" to "Muto")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modes.forEachIndexed { i, (id, name) ->
                    SegmentedButton(ringer == id, { send("ringer?mode=$id") }, SegmentedButtonDefaults.itemShape(i, modes.size)) { Text(name, maxLines = 1) }
                }
            }
            if (!policy) Need("Per Muto e Non disturbare serve un permesso") { send("grant?what=policy") }
        }
        val volumes = s.getJSONArray("volumes")
        for (i in 0 until volumes.length()) {
            val v = volumes.getJSONObject(i)
            val id = v.getString("id")
            val max = v.getInt("max").coerceAtLeast(1)
            LevelSlider(v.getString("name"), v.getInt("value"), max, { "${it * 100 / max}%" }) { send("volume?stream=$id&value=$it") }
        }
    }

    if (updated) {
        val music = s.optBoolean("music")
        TitleCard("Musica", Icons.Outlined.MusicNote) {
            Text(
                if (music) "Sta suonando" else "In pausa: riparte l'ultima app usata",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
            )
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton({ send("media?k=previous") }, Modifier.size(56.dp)) { Icon(Icons.Outlined.SkipPrevious, "Precedente") }
                FilledIconButton({ send("media?k=" + if (music) "pause" else "play") }, Modifier.size(72.dp)) {
                    Icon(if (music) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (music) "Pausa" else "Riproduci", Modifier.size(32.dp))
                }
                FilledTonalIconButton({ send("media?k=next") }, Modifier.size(56.dp)) { Icon(Icons.Outlined.SkipNext, "Successivo") }
            }
        }

        TitleCard("Schermo e luce", Icons.Outlined.BrightnessMedium) {
            if (s.has("light")) {
                val lux = s.getDouble("light")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${lux.roundToInt()} lux", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text("Luce misurata dal sensore", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(lightName(lux), style = MaterialTheme.typography.titleMedium, color = colors.primary)
                }
            } else Text("Il sensore di luce non risponde", color = colors.onSurfaceVariant)
            if (!s.optBoolean("write")) Need("Per cambiare luminosità e spegnimento serve un permesso") { send("grant?what=write") }
            else {
                LevelSlider("Luminosità", s.getInt("brightness"), 100, { "$it%" }) { send("brightness?value=$it") }
                val auto = s.optBoolean("autoBrightness")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automatica", Modifier.weight(1f))
                    Switch(auto, { send("brightness?auto=" + if (it) 1 else 0) })
                }
                Text("Si spegne dopo", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15 to "15 s", 30 to "30 s", 60 to "1 min", 120 to "2 min", 300 to "5 min", 600 to "10 min", 1800 to "30 min").forEach { (sec, name) ->
                        FilterChip(s.optInt("timeout") == sec, { send("timeout?s=$sec") }, { Text(name) }, shape = CircleShape)
                    }
                }
            }
        }
    }

    var text by remember { mutableStateOf("") }
    var speak by remember { mutableStateOf(false) }
    var big by remember { mutableStateOf(false) }
    TitleCard("Messaggio", Icons.Outlined.Message) {
        OutlinedTextField(text, { text = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Scrivi qui") }, shape = RoundedCornerShape(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(speak, { speak = !speak }, { Text("Ad alta voce") }, shape = CircleShape)
            if (updated) FilterChip(big, { big = !big }, { Text("Tutto schermo") }, shape = CircleShape)
        }
        Button({
            send("message?speak=${if (speak) 1 else 0}&full=${if (big) 1 else 0}&text=" + enc(text), "Messaggio inviato")
            text = ""
        }, Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { Text("Invia") }
    }

    if (updated) {
        var share by remember { mutableStateOf("") }
        var choosing by remember { mutableStateOf(false) }
        TitleCard("Manda al telefono", Icons.Outlined.SendToMobile) {
            OutlinedTextField(
                share, { share = it }, Modifier.fillMaxWidth(), label = { Text("Link o testo") }, maxLines = 4, shape = RoundedCornerShape(16.dp),
                trailingIcon = {
                    IconButton({
                        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
                        clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { share = it.toString() }
                    }) { Icon(Icons.Outlined.ContentPaste, "Incolla da questo telefono") }
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton({ work("") { post(ctx, "/api/cmd/clipboard", share) } }, Modifier.weight(1f), enabled = share.isNotBlank()) {
                    Text("Negli appunti", maxLines = 1)
                }
                Button({ send("open?url=" + enc(share.trim())) }, Modifier.weight(1f), enabled = share.isNotBlank() && share.length < 1500) {
                    Text("Apri link", maxLines = 1)
                }
            }
            OutlinedButton({
                work("Appunti letti e copiati anche qui") {
                    api("/api/cmd/clipboard", false).also { found ->
                        share = found
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MLControl", found))
                    }
                }
            }, Modifier.fillMaxWidth()) { Text("Leggi gli appunti dell'altro telefono") }
            OutlinedButton({ choosing = true }, Modifier.fillMaxWidth()) { Text("Apri un'app") }
        }
        if (choosing) AppPicker(api, { choosing = false }) { id, name ->
            choosing = false
            work("$name aperta sul telefono") { api("/api/apps/open?package=" + enc(id), true) }
        }
        PlansCard(api)
    }
}

/** Cursore che segue il dito e manda il valore solo quando lo lasci. */
@Composable
private fun LevelSlider(name: String, value: Int, max: Int, shown: (Int) -> String, send: (Int) -> Unit) {
    var level by remember(value, max) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, style = MaterialTheme.typography.labelLarge)
            Text(shown(level.roundToInt()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(level, { level = it }, valueRange = 0f..max.toFloat(), onValueChangeFinished = { send(level.roundToInt()) })
    }
}

@Composable
private fun AppPicker(api: Api, close: () -> Unit, open: (String, String) -> Unit) {
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var problem by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            val a = withContext(Dispatchers.IO) { JSONObject(api("/api/apps", false)).getJSONArray("apps") }
            apps = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("launch") }
                .map { it.getString("package") to it.getString("name") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message ?: "Elenco non disponibile"
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Apri un'app") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Cerca") }, singleLine = true)
                val list = apps
                if (problem.isNotEmpty()) Text(problem)
                else if (list == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list.filter { it.second.contains(search, true) }, { it.first }) { (id, name) ->
                        Text(name, Modifier.fillMaxWidth().clickable { open(id, name) }.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(close) { Text("Chiudi") } }
    )
}

internal const val DAY_LETTERS = "LMMGVSD"

internal fun daysText(days: String) = when (days) {
    "1234567" -> "Ogni giorno"
    "12345" -> "Dal lunedì al venerdì"
    "67" -> "Sabato e domenica"
    else -> days.map { listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")[it - '1'] }.joinToString(", ")
}

/** I sette giorni da toccare, da lunedì ("1") a domenica ("7"). */
@Composable
internal fun DayPicker(days: String, change: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        DAY_LETTERS.forEachIndexed { i, letter ->
            val day = '1' + i
            val on = day in days
            FilledIconToggleButton(on, { change((if (on) days.filter { it != day } else days + day).toList().sorted().joinToString("")) }, Modifier.size(36.dp)) {
                Text(letter.toString())
            }
        }
    }
}

@Composable
private fun PlansCard(api: Api) {
    val scope = rememberCoroutineScope()
    var plans by remember { mutableStateOf<List<JSONObject>?>(null) }
    var problem by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    suspend fun load() {
        val a = withContext(Dispatchers.IO) { JSONArray(api("/api/cmd/plans", false)) }
        plans = (0 until a.length()).map { a.getJSONObject(it) }.sortedBy { it.getString("time") }
    }
    fun change(path: String?) {
        scope.launch {
            try {
                if (path != null) withContext(Dispatchers.IO) { api("/api/cmd/plans/$path", true) }
                load()
                problem = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Non riuscito"
            }
        }
    }
    LaunchedEffect(Unit) { change(null) }

    TitleCard("Comandi programmati", Icons.Outlined.Schedule) {
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
        val list = plans
        if (list != null && list.isEmpty()) Text(
            "Per esempio: Muto alle 23:00 e di nuovo Suona alle 8:00. Funzionano finché MlServer è acceso.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        list?.forEach { p ->
            val id = p.getLong("id")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.getString("time"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(p.getString("name"))
                    Text(daysText(p.getString("days")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton({ change("delete?id=$id") }) { Icon(Icons.Outlined.Delete, "Elimina") }
                Switch(p.getBoolean("on"), { change("set?id=$id&on=" + if (it) 1 else 0) })
            }
        }
        FilledTonalButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Aggiungi") }
    }
    if (adding) PlanDialog({ adding = false }) { time, days, command, name ->
        adding = false
        change("add?time=${enc(time)}&days=$days&cmd=${enc(command)}&name=${enc(name)}")
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlanDialog(close: () -> Unit, save: (String, String, String, String) -> Unit) {
    val time = rememberTimePickerState(23, 0, true)
    var days by remember { mutableStateOf("1234567") }
    val actions = listOf(
        "Suona" to "ringer?mode=normal", "Vibrazione" to "ringer?mode=vibrate", "Muto" to "ringer?mode=silent",
        "Non disturbare sì" to "dnd?on=1", "Non disturbare no" to "dnd?on=0",
        "Volume musica" to "volume?stream=music&value=", "Luminosità" to "brightness?value=",
        "Musica: riproduci" to "media?k=play", "Musica: pausa" to "media?k=pause",
        "Torcia sì" to "torch?on=1", "Torcia no" to "torch?on=0", "Vibra" to "vibrate", "Messaggio a voce" to "message?speak=1&text="
    )
    var chosen by remember { mutableIntStateOf(2) }
    var level by remember { mutableFloatStateOf(50f) }
    var text by remember { mutableStateOf("") }
    val (name, command) = actions[chosen]
    val needsLevel = command.endsWith("value=")
    val needsText = command.endsWith("text=")
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Nuovo comando") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TimeInput(time, Modifier.align(Alignment.CenterHorizontally))
                DayPicker(days) { days = it }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEachIndexed { i, (label, _) -> FilterChip(chosen == i, { chosen = i }, { Text(label) }, shape = CircleShape) }
                }
                if (needsLevel) {
                    Text("$name: ${level.roundToInt()}%")
                    Slider(level, { level = it }, valueRange = 0f..100f)
                }
                if (needsText) OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Messaggio") })
            }
        },
        confirmButton = {
            TextButton({
                val value = when {
                    // il volume della musica va da 0 a 15 su Android
                    needsLevel && command.startsWith("volume") -> (level * 15 / 100).roundToInt().toString()
                    needsLevel -> level.roundToInt().toString()
                    needsText -> enc(text)
                    else -> ""
                }
                val label = when { needsLevel -> "$name ${level.roundToInt()}%"; needsText -> "Messaggio: ${text.take(40)}"; else -> name }
                save(String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute), days, command + value, label)
            }, enabled = days.isNotEmpty() && (!needsText || text.isNotBlank())) { Text("Salva") }
        },
        dismissButton = { TextButton(close) { Text("Annulla") } }
    )
}
