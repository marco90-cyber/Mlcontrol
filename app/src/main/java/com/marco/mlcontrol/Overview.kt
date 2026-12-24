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

@Composable
private fun Box(p: Palette, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, RoundedCornerShape(24.dp), p.card, p.text) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

@Composable
fun Overview(data: JSONObject) {
    val p = palette()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(data.optString("phone"), color = MaterialTheme.colorScheme.onSurfaceVariant)

        data.optJSONObject("status")?.let { s ->
            Box(p, Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (s.getBoolean("ok")) p.accent else p.warn)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(s.getString("title"), fontWeight = FontWeight.SemiBold)
                        Text(s.getString("note"), color = p.muted, fontSize = 12.sp)
                    }
                }
            }
        }

        data.optJSONArray("tiles")?.objects()?.chunked(2)?.forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { Tile(p, it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }

        data.optJSONArray("addresses")?.let { a ->
            Text("Raggiungi questo telefono", fontWeight = FontWeight.SemiBold)
            Box(p, Modifier.fillMaxWidth()) {
                for (i in 0 until a.length()) Text("http://${a.getString(i)}:${data.optInt("port")}", fontWeight = FontWeight.SemiBold)
                if (a.length() == 0) Text("Nessuna rete", color = p.muted)
            }
        }

        data.optJSONArray("services")?.objects()?.let { list ->
            Text("Servizi", fontWeight = FontWeight.SemiBold)
            Box(p, Modifier.fillMaxWidth()) {
                list.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(if (s.getBoolean("problem")) p.warn else if (s.getBoolean("on")) p.accent else p.muted)
                        Text(s.getString("name"), Modifier.weight(1f).padding(start = 12.dp))
                        Text(s.getString("state"), color = p.muted)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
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
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(p.track)) {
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

@Composable
private fun Tile(p: Palette, t: JSONObject, modifier: Modifier) {
    val title = t.getString("title")
    val icon = when (title) {
        "Temperatura" -> Icons.Outlined.Thermostat
        "Rete" -> Icons.Outlined.SwapVert
        "Batteria" -> Icons.Outlined.BatteryStd
        "Memoria in uso" -> Icons.Outlined.Storage
        else -> Icons.Outlined.Memory
    }
    Box(p, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = p.muted)
            Text(title, Modifier.padding(start = 6.dp), fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(t.getString("value"), fontSize = if (title == "Rete") 20.sp else 28.sp, fontWeight = FontWeight.SemiBold)
        if (t.getString("unit").isNotEmpty()) Text(t.getString("unit"), color = p.muted, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        val spark = t.optJSONArray("spark")
        if (spark != null) Spark(p, spark, t.optDouble("max", 0.0))
        else {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(p.track)) {
                Spacer(Modifier.fillMaxHeight().fillMaxWidth(t.optInt("percent") / 100f)
                    .clip(CircleShape).background(if (t.optBoolean("warn")) p.warn else p.accent))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(t.getString("note"), color = p.muted, fontSize = 11.sp, lineHeight = 14.sp)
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
