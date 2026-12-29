package com.marco.mlcontrol

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private fun num(value: Float, digits: Int = 1) = String.format(Locale.ITALY, "%.${digits}f", value)

private class Kind(val group: String, val name: String, val icon: ImageVector, val chart: Boolean = false, val read: (List<Float>, Float) -> Pair<String, String>)

/** Tre assi: in grande la forza totale, sotto i singoli valori. */
private fun axes(unit: String, digits: Int = 1): (List<Float>, Float) -> Pair<String, String> = { v, _ ->
    val a = v.take(3)
    "${num(sqrt(a.sumOf { (it * it).toDouble() }).toFloat(), digits)} $unit" to
        a.zip(listOf("X", "Y", "Z")).joinToString("   ") { (n, axis) -> "$axis ${num(n, digits)}" }
}

private val WINDS = listOf("Nord", "Nord-est", "Est", "Sud-est", "Sud", "Sud-ovest", "Ovest", "Nord-ovest")

private fun orientation(v: List<Float>): FloatArray {
    val matrix = FloatArray(9)
    SensorManager.getRotationMatrixFromVector(matrix, v.take(4).toFloatArray())
    return SensorManager.getOrientation(matrix, FloatArray(3)).map { Math.toDegrees(it.toDouble()).toFloat() }.toFloatArray()
}

private fun heading(v: List<Float>) = (orientation(v)[0] + 360) % 360

private fun altitude(hpa: Float) = 44330f * (1 - (hpa / 1013.25f).toDouble().pow(1 / 5.255).toFloat())

private const val ENVIRONMENT = "Ambiente"
private const val MOTION = "Movimento"
private const val POSITION = "Direzione e inclinazione"
private const val BODY = "Passi e corpo"
private const val OTHER = "Altri sensori"

private fun turned(v: List<Float>): Pair<String, String> {
    val o = orientation(v)
    return "${num(o[1], 0)}° avanti, ${num(o[2], 0)}° di lato" to "Rotazione ${num((o[0] + 360) % 360, 0)}°"
}

private val KINDS: Map<Int, Kind> = mapOf(
    Sensor.TYPE_LIGHT to Kind(ENVIRONMENT, "Luce", Icons.Outlined.LightMode, true) { v, _ -> "${v[0].roundToInt()} lux" to lightName(v[0].toDouble()) },
    Sensor.TYPE_PROXIMITY to Kind(ENVIRONMENT, "Prossimità", Icons.Outlined.PanTool) { v, max ->
        (if (v[0] < minOf(max, 5f)) "Coperto" else "Libero") to "Qualcosa vicino allo schermo"
    },
    Sensor.TYPE_PRESSURE to Kind(ENVIRONMENT, "Pressione", Icons.Outlined.Compress, true) { v, _ ->
        "${num(v[0])} hPa" to "Altitudine stimata ${altitude(v[0]).roundToInt()} m"
    },
    Sensor.TYPE_AMBIENT_TEMPERATURE to Kind(ENVIRONMENT, "Temperatura dell'aria", Icons.Outlined.Thermostat, true) { v, _ -> "${num(v[0])} °C" to "" },
    Sensor.TYPE_RELATIVE_HUMIDITY to Kind(ENVIRONMENT, "Umidità", Icons.Outlined.WaterDrop, true) { v, _ -> "${num(v[0], 0)}%" to "" },
    Sensor.TYPE_ACCELEROMETER to Kind(MOTION, "Accelerometro", Icons.Outlined.Speed, true, axes("m/s²")),
    Sensor.TYPE_LINEAR_ACCELERATION to Kind(MOTION, "Accelerazione senza gravità", Icons.Outlined.Moving, true, axes("m/s²")),
    Sensor.TYPE_GYROSCOPE to Kind(MOTION, "Giroscopio", Icons.Outlined.ScreenRotation, true, axes("rad/s", 2)),
    Sensor.TYPE_GRAVITY to Kind(MOTION, "Gravità", Icons.Outlined.ArrowDownward, false, axes("m/s²")),
    Sensor.TYPE_MAGNETIC_FIELD to Kind(POSITION, "Campo magnetico", Icons.Outlined.Sensors, true, axes("µT", 0)),
    Sensor.TYPE_ROTATION_VECTOR to Kind(POSITION, "Inclinazione", Icons.Outlined.ScreenRotationAlt) { v, _ -> turned(v) },
    Sensor.TYPE_GAME_ROTATION_VECTOR to Kind(POSITION, "Rotazione per giochi", Icons.Outlined.SportsEsports) { v, _ -> turned(v) },
    Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR to Kind(POSITION, "Rotazione geomagnetica", Icons.Outlined.Public) { v, _ -> turned(v) },
    @Suppress("DEPRECATION")
    Sensor.TYPE_ORIENTATION to Kind(POSITION, "Orientamento", Icons.Outlined.Explore) { v, _ ->
        "${num(v[0], 0)}°" to v.drop(1).joinToString("   ") { num(it, 0) + "°" }
    },
    Sensor.TYPE_HINGE_ANGLE to Kind(POSITION, "Angolo della cerniera", Icons.Outlined.MenuBook) { v, _ -> "${num(v[0], 0)}°" to "" },
    Sensor.TYPE_STEP_COUNTER to Kind(BODY, "Contapassi", Icons.Outlined.DirectionsWalk) { v, _ -> "${v[0].roundToInt()} passi" to "Dall'ultima accensione" },
    Sensor.TYPE_STEP_DETECTOR to Kind(BODY, "Rilevatore di passi", Icons.Outlined.DirectionsRun) { _, _ -> "Passo rilevato" to "" },
    Sensor.TYPE_HEART_RATE to Kind(BODY, "Battito", Icons.Outlined.FavoriteBorder, true) { v, _ -> "${v[0].roundToInt()} bpm" to "" },
    Sensor.TYPE_SIGNIFICANT_MOTION to Kind(MOTION, "Movimento significativo", Icons.Outlined.DirectionsCar) { _, _ -> "" to "" }
)

/** Tutti i sensori del telefono controllato, dal vivo. */
@Composable
fun SensorsPage(api: Api) {
    var problem by remember { mutableStateOf("") }
    val data = poll(api, "/api/sensors", 0, 700) { problem = it }
    val history = remember { mutableStateMapOf<Int, List<Float>>() }
    var showOther by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    val sensors = remember(data) {
        data?.getJSONArray("sensors")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
    }
    fun values(s: JSONObject) = s.getJSONArray("values").let { v -> (0 until v.length()).map { v.getDouble(it).toFloat() } }
    LaunchedEffect(data) {
        sensors.forEach { s ->
            val type = s.getInt("type")
            val v = values(s)
            if (KINDS[type]?.chart == true && v.isNotEmpty()) {
                val main = if (v.size >= 3 && type !in setOf(Sensor.TYPE_LIGHT, Sensor.TYPE_PRESSURE)) sqrt(v.take(3).sumOf { (it * it).toDouble() }).toFloat() else v[0]
                history[type] = (history[type].orEmpty() + main).takeLast(60)
            }
        }
    }
    if (problem.isNotEmpty()) Text(
        if (problem == "Non trovato") "Aggiorna MlServer sul telefono per leggere i sensori" else problem,
        Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = colors.error
    )
    if (data == null) {
        if (problem.isEmpty()) Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    // bussola in evidenza, se il telefono la sa calcolare
    sensors.firstOrNull { it.getInt("type") == Sensor.TYPE_ROTATION_VECTOR && it.getJSONArray("values").length() >= 3 }?.let { s ->
        val degrees = heading(values(s))
        HeroCard {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Navigation, null, Modifier.size(64.dp).rotate(-degrees))
                Column {
                    Text("${degrees.roundToInt() % 360}° ${WINDS[((degrees + 22.5f) / 45).toInt() % 8]}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("Dove punta il lato alto del telefono. La freccia indica il nord.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    val groups = sensors.groupBy { KINDS[it.getInt("type")]?.group ?: OTHER }
    listOf(ENVIRONMENT, MOTION, POSITION, BODY).forEach { group ->
        val list = groups[group] ?: return@forEach
        Text(group, Modifier.padding(start = 24.dp, top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        list.forEach { s ->
            val type = s.getInt("type")
            val kind = KINDS.getValue(type)
            val v = values(s)
            val (main, detail) = if (s.getString("state") == "ok" && v.isNotEmpty()) runCatching { kind.read(v, s.getDouble("max").toFloat()) }.getOrDefault("—" to "")
            else when (s.getString("state")) {
                "denied" -> "—" to "Serve un permesso in MlServer (Attività fisica)"
                "once" -> "Presente" to "Avvisa una volta sola: non ha un valore da leggere"
                else -> "—" to "In attesa di un segnale"
            }
            SensorCard(kind, main, detail, history[type])
        }
    }
    groups[OTHER]?.let { list ->
        TextButton({ showOther = !showOther }, Modifier.padding(horizontal = 16.dp)) {
            Text(if (showOther) "Nascondi gli altri" else "Altri ${list.size} sensori del produttore")
        }
        if (showOther) list.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(s.getString("name"))
                Text(
                    values(s).take(6).joinToString("   ") { num(it, 2) }.ifEmpty { "Nessun valore" },
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SensorCard(kind: Kind, main: String, detail: String, history: List<Float>?) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), RoundedCornerShape(24.dp), colors.surfaceContainerHigh) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(kind.icon, null, tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text(kind.name, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(main, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (history != null && history.size > 1) Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                val low = history.min()
                val range = (history.max() - low).coerceAtLeast(0.0001f)
                val line = Path()
                history.forEachIndexed { i, v ->
                    val x = size.width * i / (history.size - 1)
                    val y = (size.height - 4) * (1 - (v - low) / range) + 2
                    if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
                }
                drawPath(line, colors.primary, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** Tacche del segnale, da 0 a 4; -1 se non c'è campo. */
@Composable
private fun Bars(bars: Int) {
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.size(36.dp, 28.dp)) {
        val step = size.width / 4
        for (i in 0..3) {
            val height = size.height * (i + 1) / 4
            drawRoundRect(if (i < bars) on else off, Offset(i * step, size.height - height), Size(step * 0.7f, height), CornerRadius(3.dp.toPx()))
        }
    }
}

@Composable
private fun SignalRow(bars: Int, title: String, note: String, used: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Bars(bars)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (used) Surface(shape = RoundedCornerShape(50), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
            Text("In uso", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Quante tacche ha il telefono controllato e con quale rete. */
@Composable
fun SignalCard(data: JSONObject?) {
    val s = data?.optJSONObject("signal") ?: return
    val bars = s.optInt("bars", -1)
    fun dbm(o: JSONObject) = if (o.has("dbm")) "${o.getInt("dbm")} dBm" else ""
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), RoundedCornerShape(24.dp),
        MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (bars < 0) SignalRow(0, "Rete mobile", "Nessun segnale o SIM assente", false)
            else SignalRow(
                bars, listOf(s.optString("kind"), s.optString("operator")).filter { it.isNotEmpty() }.joinToString(" · "),
                listOf("$bars tacche su 4", dbm(s), if (s.optBoolean("roaming")) "roaming" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                s.optString("used") == "mobile"
            )
            s.optJSONObject("wifi")?.let { w ->
                SignalRow(
                    w.optInt("bars"), "Wi-Fi" + w.optString("name").let { if (it.isEmpty()) "" else " · $it" },
                    "${w.optInt("bars")} tacche su 4 · ${dbm(w)} · ${w.optInt("speed")} Mbit/s", s.optString("used") == "wifi"
                )
            }
        }
    }
}
