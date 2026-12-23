// Schermata ripresa dalla "Overview" di Homedroid (GPL-3.0, https://github.com/sudiptacmd/homedroid).
package com.marco.mlcontrol

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private class Palette(val card: Color, val line: Color, val text: Color, val muted: Color, val accent: Color, val warn: Color, val track: Color)

@Composable
private fun palette() =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Palette(
        Color(0xFF161E1A), Color(0xFF2A3830), Color(0xFFE8F1EC), Color(0xFF92A89B), Color(0xFF6FDC9A), Color(0xFFF5C04E), Color(0xFF0A0F0C)
    ) else Palette(
        Color(0xFFFFFFFF), Color(0xFFD5E0D9), Color(0xFF16211B), Color(0xFF5D6F64), Color(0xFF1F9D5C), Color(0xFFB97D00), Color(0xFFE3EBE6)
    )

@Composable
private fun Box(p: Palette, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, RoundedCornerShape(12.dp), p.card, p.text, border = BorderStroke(1.dp, p.line)) {
        Column(Modifier.padding(14.dp), content = content)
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
