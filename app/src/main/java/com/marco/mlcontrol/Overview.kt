// Schermata ripresa dalla "Overview" di Homedroid (GPL-3.0, https://github.com/sudiptacmd/homedroid).
package com.marco.mlcontrol

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private class Palette(val card: Color, val line: Color, val text: Color, val muted: Color, val accent: Color, val warn: Color, val track: Color)

@Composable
private fun palette() = MaterialTheme.colorScheme.let { c ->
    Palette(c.surfaceContainerHigh, c.outlineVariant, c.onSurface, c.onSurfaceVariant, c.primary, c.tertiary, c.surfaceContainerLowest)
}

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

/** La pagina iniziale: come sta il telefono, le scorciatoie e i dati dal vivo. */
@Composable
fun Overview(name: String, data: JSONObject?, problem: String, ring: () -> Unit, open: (String) -> Unit) {
    val p = palette()
    val colors = MaterialTheme.colorScheme
    val tiles = data?.optJSONArray("tiles")?.objects().orEmpty().associateBy { it.getString("title") }
    val status = data?.optJSONObject("status")
    val services = data?.optJSONArray("services")?.objects().orEmpty()
    val warning = problem.isNotEmpty()

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // stato e batteria
        Surface(
            Modifier.fillMaxWidth(), RoundedCornerShape(28.dp),
            if (warning) colors.errorContainer else colors.primaryContainer,
            if (warning) colors.onErrorContainer else colors.onPrimaryContainer
        ) {
            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val ink = LocalContentColor.current
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val phone = data?.optString("phone").orEmpty().split(" · ")
                    Text(name.ifEmpty { phone[0] }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(phone.take(2).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when {
                                warning -> Icons.Outlined.CloudOff
                                status == null -> Icons.Outlined.Sync
                                status.getBoolean("ok") -> Icons.Outlined.CheckCircle
                                else -> Icons.Outlined.ErrorOutline
                            }, null, Modifier.size(20.dp)
                        )
                        Text(problem.ifEmpty { status?.getString("title") ?: "Collegamento…" }, fontWeight = FontWeight.SemiBold)
                    }
                    if (!warning && phone.size > 2) Text(phone[2].replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall)
                }
                tiles["Batteria"]?.let { b ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                { b.optInt("percent") / 100f }, Modifier.fillMaxSize(), strokeWidth = 8.dp,
                                color = if (b.optBoolean("warn")) colors.error else ink, trackColor = ink.copy(alpha = 0.15f)
                            )
                            Text(b.getString("value") + "%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val charging = b.getString("note") == "In carica"
                            if (charging) Icon(Icons.Outlined.Bolt, null, Modifier.size(14.dp))
                            Text(if (charging) "In carica" else "Batteria", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // scorciatoie
        listOf(
            listOf(
                Triple("Suona", Icons.Outlined.NotificationsActive, ring), Triple("Schermo", Icons.Outlined.Smartphone) { open("screen") },
                Triple("Camera", Icons.Outlined.PhotoCamera) { open("camera") }, Triple("File", Icons.Outlined.Folder) { open("files") }
            ),
            listOf(
                Triple("Comandi", Icons.Outlined.SettingsRemote) { open("cmd") }, Triple("Microfono", Icons.Outlined.Mic) { open("mic") },
                Triple("Sensori", Icons.Outlined.Sensors) { open("sensors") }, Triple("Aggiorna", Icons.Outlined.SystemUpdate) { open("update") }
            )
        ).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, icon, action) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(onClick = action).padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(colors.secondaryContainer), contentAlignment = Alignment.Center
                        ) { Icon(icon, null, tint = colors.onSecondaryContainer) }
                        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
    if (data == null) {
        if (!warning) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (!warning) LinkCard()
    SignalCard(data)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles["Rete"]?.let { Meter(p, it, Modifier.fillMaxWidth()) { open("net") } }
        listOf(
            listOf("Memoria in uso" to "files", "RAM in uso" to "info"),
            listOf("Frequenza CPU" to "info", "Temperatura" to "info")
        ).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (title, page) -> tiles[title]?.let { t -> Meter(p, t, Modifier.weight(1f).fillMaxHeight()) { open(page) } } }
            }
        }

        val alerts = data.optJSONArray("alerts")?.objects().orEmpty().takeLast(3).asReversed()
        if (alerts.isNotEmpty()) Section(p, "Ultimi avvisi", Icons.Outlined.NotificationsNone) {
            val now = System.currentTimeMillis()
            alerts.forEach { a ->
                Column {
                    Text(a.getString("text"))
                    Text(
                        android.text.format.DateUtils.getRelativeTimeSpanString(a.getLong("time"), now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
                        color = p.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (services.isNotEmpty()) Section(p, "Servizi", Icons.Outlined.Tune) {
            // prima quelli da sistemare
            services.sortedBy { if (it.getBoolean("problem")) 0 else if (it.getBoolean("on")) 1 else 2 }.forEach { s ->
                val bad = s.getBoolean("problem")
                val on = s.getBoolean("on")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (bad) Icons.Outlined.ErrorOutline else if (on) Icons.Outlined.CheckCircle else Icons.Outlined.RemoveCircleOutline,
                        null, Modifier.size(20.dp), tint = if (bad) colors.error else if (on) p.accent else p.muted
                    )
                    Text(s.getString("name"), Modifier.weight(1f))
                    Text(s.getString("state"), color = if (bad) colors.error else p.muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        data.optJSONArray("addresses")?.takeIf { it.length() > 0 }?.let { a ->
            Section(p, "Indirizzi del telefono", Icons.Outlined.Link) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column { for (i in 0 until a.length()) Text("http://${a.getString(i)}:${data.optInt("port")}") }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun Section(p: Palette, title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), p.card, p.text) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), tint = p.accent)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}

class Category(val id: String, val name: String, val note: String, val icon: ImageVector, val value: String? = null)

/** Le categorie con la stessa grafica della Panoramica: riquadro di stato e schede a due colonne. */
@Composable
fun CategoryGrid(
    data: JSONObject?, title: String?, note: String, ok: Boolean,
    categories: List<Category>, onStatus: (() -> Unit)?, onOpen: (String) -> Unit
) {
    val p = palette()
    val tiles = data?.optJSONArray("tiles")?.objects().orEmpty().associateBy { it.getString("title") }
    val services = data?.optJSONArray("services")?.objects().orEmpty().associateBy { it.getString("name") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (title != null) Surface(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .then(if (onStatus != null) Modifier.clickable(onClick = onStatus) else Modifier),
            RoundedCornerShape(24.dp), p.card, p.text
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(if (ok) p.accent else p.warn)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(note, color = p.muted, fontSize = 12.sp)
                }
                if (onStatus != null) Icon(Icons.Outlined.ChevronRight, null, tint = p.muted)
            }
        }
        categories.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { CategoryTile(p, it, tiles, services, Modifier.weight(1f).fillMaxHeight()) { onOpen(it.id) } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun CategoryTile(
    p: Palette, c: Category, tiles: Map<String, JSONObject>, services: Map<String, JSONObject>,
    modifier: Modifier, onClick: () -> Unit
) {
    // ogni scheda mostra, se c'è, il dato dal vivo che la riguarda
    val tile = when (c.id) {
        "net" -> tiles["Rete"]
        "files" -> tiles["Memoria in uso"]
        "info" -> tiles["Batteria"]
        else -> null
    }
    val state = when (c.id) {
        "server" -> services["Server web"]
        "camera" -> services["Fotocamera da remoto"]
        "mic" -> services["Microfono da remoto"]
        "functions" -> services["Accesso ai file"]
        else -> null
    }?.optString("state")
    Surface(onClick, modifier, shape = RoundedCornerShape(24.dp), color = p.card, contentColor = p.text) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(c.icon, null, Modifier.size(16.dp), tint = p.muted)
                Text(c.name, Modifier.padding(start = 6.dp), fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            val value = c.value ?: tile?.getString("value") ?: when {
                c.id == "cmd" -> "Pronti"
                c.id == "functions" -> "File: ${state ?: "-"}"
                else -> state
            }
            if (value != null) {
                Text(value, fontSize = if (value.length > 6) 20.sp else 28.sp, fontWeight = FontWeight.SemiBold)
                val unit = tile?.optString("unit").orEmpty()
                if (unit.isNotEmpty()) Text(unit, color = p.muted, fontSize = 12.sp)
            } else Icon(c.icon, null, Modifier.size(32.dp), tint = p.accent)
            Spacer(Modifier.height(10.dp))
            val spark = tile?.optJSONArray("spark")
            if (spark != null) Spark(p, spark, tile.optDouble("max", 0.0))
            else if (tile != null) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(p.track)) {
                    Spacer(Modifier.fillMaxHeight().fillMaxWidth(tile.optInt("percent") / 100f).clip(CircleShape).background(p.accent))
                }
            }
            if (tile != null) Spacer(Modifier.height(10.dp))
            Text(c.note, color = p.muted, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Spacer(Modifier.size(8.dp).clip(CircleShape).background(color))
}

/** Un dato dal vivo con grafico o barra; toccandolo si apre la sua categoria. */
@Composable
private fun Meter(p: Palette, t: JSONObject, modifier: Modifier, onClick: () -> Unit) {
    val title = t.getString("title")
    val icon = when (title) {
        "Temperatura" -> Icons.Outlined.Thermostat
        "Rete" -> Icons.Outlined.SwapVert
        "Memoria in uso" -> Icons.Outlined.Storage
        else -> Icons.Outlined.Memory
    }
    val warn = t.optBoolean("warn")
    Surface(onClick, modifier, shape = RoundedCornerShape(24.dp), color = p.card, contentColor = p.text) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), tint = if (warn) p.warn else p.accent)
                Text(
                    when (title) { "Memoria in uso" -> "Memoria"; "RAM in uso" -> "RAM"; "Frequenza CPU" -> "CPU"; "Rete" -> "Traffico di rete"; else -> title },
                    style = MaterialTheme.typography.labelLarge, color = p.muted
                )
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t.getString("value"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (t.getString("unit").isNotEmpty()) Text(t.getString("unit"), Modifier.padding(bottom = 3.dp), color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
            val spark = t.optJSONArray("spark")
            if (spark != null) Spark(p, spark, t.optDouble("max", 0.0))
            else LinearProgressIndicator(
                { t.optInt("percent") / 100f }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                color = if (warn) p.warn else p.accent, trackColor = p.track
            )
            Text(t.getString("note"), color = p.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Spark(p: Palette, series: JSONArray, fixedMax: Double) {
    val lines = (0 until series.length()).map { i ->
        val a = series.getJSONArray(i)
        (0 until a.length()).map { a.getDouble(it) }
    }
    val max = if (fixedMax > 0) fixedMax else (lines.flatten().maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
        lines.filter { it.size > 1 }.forEach { values ->
            val line = Path()
            values.forEachIndexed { i, v ->
                val x = size.width * i / (values.size - 1)
                val y = size.height - (v / max).toFloat() * (size.height - 2f) - 1f
                if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            val area = Path().apply {
                addPath(line)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, p.accent.copy(alpha = 0.18f))
            drawPath(line, p.accent, style = Stroke(1.5.dp.toPx()))
        }
    }
}
