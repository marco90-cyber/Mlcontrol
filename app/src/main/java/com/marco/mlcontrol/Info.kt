package com.marco.mlcontrol

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class Battery(val level: Int, val charging: Boolean, val full: Boolean, val temp: Float, val volt: Float, val health: Int)

fun battery(ctx: Context): Battery {
    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    fun extra(name: String) = i?.getIntExtra(name, 0) ?: 0
    val scale = extra(BatteryManager.EXTRA_SCALE).coerceAtLeast(1)
    val status = extra(BatteryManager.EXTRA_STATUS)
    val level = extra(BatteryManager.EXTRA_LEVEL) * 100 / scale
    return Battery(
        level,
        extra(BatteryManager.EXTRA_PLUGGED) != 0,
        status == BatteryManager.BATTERY_STATUS_FULL || level >= 100,
        extra(BatteryManager.EXTRA_TEMPERATURE) / 10f,
        extra(BatteryManager.EXTRA_VOLTAGE) / 1000f,
        extra(BatteryManager.EXTRA_HEALTH)
    )
}

/** Spazio interno: libero e totale in byte. */
fun storage(): Pair<Long, Long> {
    val s = StatFs(Environment.getDataDirectory().path)
    return s.availableBytes to s.totalBytes
}

fun networkType(ctx: Context): String {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Nessuna"
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Dati mobili"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cavo"
        else -> "Altra"
    }
}

fun addresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .mapNotNull { it.hostAddress }
}.getOrDefault(emptyList())

fun granted(ctx: Context, permission: String) =
    ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

fun hasLocation(ctx: Context) =
    granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION) || granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

fun lastLocation(ctx: Context): Location? {
    if (!hasLocation(ctx)) return null
    val lm = ctx.getSystemService(LocationManager::class.java)
    return lm.getProviders(true)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}

/** Posizione anche con l'app chiusa: serve per leggerla dopo l'avvio automatico. */
fun hasBackgroundLocation(ctx: Context) =
    hasLocation(ctx) && (Build.VERSION.SDK_INT < 29 || granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

@Suppress("DEPRECATION")
fun hasUsageAccess(ctx: Context): Boolean {
    val ops = ctx.getSystemService(AppOpsManager::class.java)
    val name = AppOpsManager.OPSTR_GET_USAGE_STATS
    val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(name, Process.myUid(), ctx.packageName)
    else ops.checkOpNoThrow(name, Process.myUid(), ctx.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun size(bytes: Long) =
    if (bytes >= 1_000_000_000) String.format(Locale.ITALY, "%.1f GB", bytes / 1e9)
    else String.format(Locale.ITALY, "%.0f MB", bytes / 1e6)

private fun duration(ms: Long): String {
    val min = ms / 60000
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}

private fun clock(ms: Long) = SimpleDateFormat("dd/MM HH:mm", Locale.ITALY).format(Date(ms))

private fun section(title: String, rows: List<Pair<String, String>>) = JSONObject()
    .put("title", title)
    .put("rows", JSONArray(rows.map { JSONArray().put(it.first).put(it.second) }))

/** Tutto quello che browser e client mostrano. */
fun snapshot(ctx: Context): JSONObject {
    val b = battery(ctx)
    val health = when (b.health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Buona"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Surriscaldata"
        BatteryManager.BATTERY_HEALTH_COLD -> "Fredda"
        BatteryManager.BATTERY_HEALTH_DEAD, BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE,
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Da controllare"
        else -> "Sconosciuta"
    }
    val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    val (free, total) = storage()

    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    val net = mutableListOf("Connessione" to networkType(ctx))
    if (Build.VERSION.SDK_INT >= 29 && caps != null && caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
        net += "Segnale" to "${caps.signalStrength} dBm"
    }
    ctx.getSystemService(TelephonyManager::class.java)?.networkOperatorName
        ?.takeIf { it.isNotBlank() }?.let { net += "Operatore" to it }
    net += "Indirizzi IP" to addresses().joinToString(", ").ifEmpty { "-" }
    val mobile = TrafficStats.getMobileRxBytes() + TrafficStats.getMobileTxBytes()
    val all = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes()
    net += "Dati mobili dall'accensione" to size(mobile.coerceAtLeast(0))
    net += "Traffico totale dall'accensione" to size(all.coerceAtLeast(0))

    val sections = JSONArray()
        .put(section("Telefono", listOf(
            "Modello" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to Build.VERSION.RELEASE,
            "Acceso da" to duration(SystemClock.elapsedRealtime())
        )))
        .put(section("Batteria", listOf(
            "Carica" to "${b.level}%" + if (b.charging) " (in carica)" else "",
            "Temperatura" to String.format(Locale.ITALY, "%.1f °C", b.temp),
            "Tensione" to String.format(Locale.ITALY, "%.2f V", b.volt),
            "Salute" to health
        )))
        .put(section("Memoria", listOf(
            "Spazio libero" to "${size(free)} di ${size(total)}",
            "RAM libera" to "${size(mem.availMem)} di ${size(mem.totalMem)}"
        )))
        .put(section("Rete", net))

    val loc = lastLocation(ctx)
    sections.put(section("Posizione", when {
        !hasLocation(ctx) -> listOf("Stato" to "Permesso non concesso")
        loc == null -> listOf("Stato" to "In attesa del primo segnale")
        else -> listOf(
            "Coordinate" to String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude),
            "Precisione" to "${loc.accuracy.toInt()} m",
            "Rilevata" to clock(loc.time)
        )
    }))

    val pm = ctx.packageManager
    fun label(pkg: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val apps = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()

    val usage = if (!hasUsageAccess(ctx)) listOf("Stato" to "Accesso all'utilizzo non concesso") else {
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        ctx.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(start, System.currentTimeMillis())
            .values.filter { it.totalTimeInForeground >= 60000 && it.packageName in apps }
            .sortedByDescending { it.totalTimeInForeground }
            .take(15)
            .map { (label(it.packageName) ?: it.packageName) to duration(it.totalTimeInForeground) }
            .ifEmpty { listOf("Stato" to "Nessun utilizzo oggi") }
    }
    sections.put(section("Utilizzo di oggi", usage))
    sections.put(section("App installate (${apps.size})",
        listOf("Elenco" to apps.mapNotNull { label(it) }.sortedBy { it.lowercase() }.joinToString(", "))))

    Metrics.sample()
    val cpu = Metrics.cpuList()
    val down = Metrics.downList()
    val up = Metrics.upList()
    fun speed(bytes: Long) = if (bytes >= 1_000_000) String.format(Locale.ITALY, "%.1f MB/s", bytes / 1e6)
    else "${bytes / 1000} KB/s"
    fun gb(bytes: Long) = String.format(Locale.ITALY, "%.1f", bytes / 1e9)
    fun tile(title: String, value: String, unit: String, note: String) =
        JSONObject().put("title", title).put("value", value).put("unit", unit).put("note", note)
    fun percent(part: Long, whole: Long) = (part * 100 / whole.coerceAtLeast(1)).toInt().coerceIn(0, 100)
    val hot = b.temp >= 40

    // stesso ordine della panoramica di Homedroid
    val tiles = JSONArray()
        .put(tile("Frequenza CPU", cpu.lastOrNull()?.toString() ?: "-", "%", "${Runtime.getRuntime().availableProcessors()} core")
            .put("spark", JSONArray().put(JSONArray(cpu))).put("max", 100))
        .put(tile("Temperatura", String.format(Locale.ITALY, "%.1f", b.temp), "°C", "Batteria · " + if (hot) "alta" else "normale")
            .put("percent", (b.temp * 100 / 60).toInt().coerceIn(0, 100)).put("warn", hot))
        .put(tile("Rete", "↓ " + speed(down.lastOrNull() ?: 0), "", "↑ ${speed(up.lastOrNull() ?: 0)} in invio · tutto il telefono")
            .put("spark", JSONArray().put(JSONArray(down)).put(JSONArray(up))))
        .put(tile("Batteria", b.level.toString(), "%", if (b.charging) "In carica" else "Non in carica")
            .put("percent", b.level).put("warn", b.level <= 20))
        .put(tile("RAM in uso", gb(mem.totalMem - mem.availMem), "/ ${gb(mem.totalMem)} GB", "${gb(mem.availMem)} GB liberi")
            .put("percent", percent(mem.totalMem - mem.availMem, mem.totalMem)))
        .put(tile("Memoria in uso", gb(total - free), "/ ${gb(total)} GB", "${gb(free)} GB liberi")
            .put("percent", percent(total - free, total)))

    fun service(name: String, on: Boolean, yes: String, no: String, needed: Boolean = false) =
        JSONObject().put("name", name).put("state", if (on) yes else no).put("on", on).put("problem", needed && !on)
    val filesOn = prefs(ctx).getBoolean("files", false) && hasFileAccess(ctx)
    val services = JSONArray()
        .put(service("Server web", ServerService.running.value, "Attivo", "Spento", needed = true))
        .put(service("Posizione", hasLocation(ctx), "Concessa", "Da concedere", needed = true))
        .put(service("Utilizzo delle app", hasUsageAccess(ctx), "Concesso", "Da concedere", needed = true))
        .put(service("Accesso ai file", filesOn, "Attivo", "Spento"))
        .put(service("Microfono da remoto", prefs(ctx).getBoolean("mic", false) && hasMic(ctx), "Attivo", "Spento"))
        .put(service("Fotocamera da remoto", prefs(ctx).getBoolean("camera", false) && hasCamera(ctx), "Attiva", "Spenta"))
        .put(service("Avvio automatico", prefs(ctx).getBoolean("autostart", false), "Attivo", "Spento"))
    val list = (0 until services.length()).map { services.getJSONObject(it) }
    val attention = hot || list.any { it.getBoolean("problem") }
    val awake = duration(SystemClock.elapsedRealtime())
    val status = JSONObject().put("ok", !attention)
        .put("title", if (attention) "Qualcosa richiede attenzione" else "Tutto a posto")
        .put("note", "${list.count { it.getBoolean("on") }} servizi attivi su ${list.size} · acceso da $awake")

    val result = JSONObject().put("sections", sections).put("alerts", Alerts.all(ctx)).put("tiles", tiles)
        .put("status", status).put("services", services)
        .put("addresses", JSONArray(addresses())).put("port", PORT)
        .put("phone", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · acceso da $awake")
    if (loc != null) {
        result.put("map", String.format(Locale.US,
            "https://www.openstreetmap.org/?mlat=%f&mlon=%f#map=17/%f/%f",
            loc.latitude, loc.longitude, loc.latitude, loc.longitude))
    }
    return result
}
