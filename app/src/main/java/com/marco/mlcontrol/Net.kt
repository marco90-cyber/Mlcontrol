package com.marco.mlcontrol

import android.annotation.SuppressLint
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Piccolo registro salvato sul telefono (eventi del server e disconnessioni). */
class Journal(private val name: String, private val max: Int = 100) {
    @Synchronized
    fun all(ctx: Context): JSONArray = JSONArray(prefs(ctx).getString(name, "[]"))

    @Synchronized
    fun add(ctx: Context, text: String) {
        val old = all(ctx)
        val list = (0 until old.length()).map { old.getJSONObject(it) }.takeLast(max - 1) +
            JSONObject().put("time", System.currentTimeMillis()).put("text", text)
        prefs(ctx).edit().putString(name, JSONArray(list).toString()).apply()
    }
}

val netHistory = Journal("netlog")
val serverEvents = Journal("events")

/** Avvisi automatici che si possono spegnere uno per uno. */
val ALERT_TYPES = listOf(
    "battery" to "Batteria scarica o carica", "heat" to "Surriscaldamento", "space" to "Memoria quasi piena",
    "network" to "Rete e Internet", "place" to "Spostamento"
)

fun alertOn(ctx: Context, id: String) = prefs(ctx).getBoolean("alert_$id", true)

fun rows(title: String, list: List<Pair<String, String>>): JSONObject =
    JSONObject().put("title", title).put("rows", JSONArray(list.map { JSONArray().put(it.first).put(it.second) }))

fun bytesText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(java.util.Locale.ITALY, "%.2f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(java.util.Locale.ITALY, "%.1f MB", bytes / 1e6)
    else -> "${bytes / 1000} KB"
}

private fun transport(c: NetworkCapabilities?) = when {
    c == null -> ""
    c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
    c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
    c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Rete mobile"
    c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cavo (Ethernet/USB)"
    else -> "Altra rete"
}

/** Tiene la cronologia delle disconnessioni e riconosce il 5G mentre il server è acceso. */
class NetWatch(private val ctx: Context) {
    companion object {
        @Volatile var fiveG = ""
    }

    private val connectivity = ctx.getSystemService(ConnectivityManager::class.java)
    private val phone = ctx.getSystemService(TelephonyManager::class.java)
    private var type = ""
    private var lostAt = 0L
    private var display: Any? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val now = transport(capabilities)
            if (now == type) return
            val away = if (lostAt > 0) (System.currentTimeMillis() - lostAt) / 1000 else -1
            val after = if (away < 0) "" else " dopo " + if (away >= 60) "${away / 60} min" else "$away s"
            netHistory.add(ctx, "Connesso: $now$after")
            if (away >= 60 && alertOn(ctx, "network")) Alerts.add(ctx, "Internet tornato$after")
            type = now
            lostAt = 0
        }

        override fun onLost(network: Network) {
            netHistory.add(ctx, "Connessione persa ($type)")
            type = ""
            lostAt = System.currentTimeMillis()
        }
    }

    fun start() {
        type = transport(connectivity.getNetworkCapabilities(connectivity.activeNetwork))
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            val listener = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                    fiveG = when (info.overrideNetworkType) {
                        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G"
                        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G avanzato"
                        else -> ""
                    }
                }
            }
            phone.registerTelephonyCallback(ctx.mainExecutor, listener)
            display = listener
        }
    }

    fun stop() {
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            (display as? TelephonyCallback)?.let { phone.unregisterTelephonyCallback(it) }
        }
    }
}

object Net {
    private val missing = "Non disponibile"

    @SuppressLint("MissingPermission")
    private fun mobile(ctx: Context): List<Pair<String, String>> {
        val t = ctx.getSystemService(TelephonyManager::class.java)
        val kind = runCatching {
            when (t.dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G"
                TelephonyManager.NETWORK_TYPE_LTE -> NetWatch.fiveG.ifEmpty { "4G (LTE)" }
                TelephonyManager.NETWORK_TYPE_UNKNOWN -> missing
                TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE -> "2G"
                else -> "3G"
            }
        }.getOrDefault(missing)
        val signal = runCatching {
            if (Build.VERSION.SDK_INT < 28) return@runCatching missing
            val s = t.signalStrength ?: return@runCatching missing
            val dbm = if (Build.VERSION.SDK_INT >= 29) s.cellSignalStrengths.firstOrNull()?.dbm else null
            "${s.level} di 4" + (if (dbm != null) " ($dbm dBm)" else "")
        }.getOrDefault(missing)
        return listOf(
            "Operatore" to t.networkOperatorName.orEmpty().ifEmpty { missing },
            "SIM" to t.simOperatorName.orEmpty().ifEmpty { missing },
            "Tipo di rete" to kind,
            "Segnale" to signal,
            "Roaming" to if (t.isNetworkRoaming) "Sì" else "No"
        )
    }

    @Suppress("DEPRECATION")
    private fun wifi(ctx: Context): List<Pair<String, String>> {
        val info = ctx.applicationContext.getSystemService(WifiManager::class.java).connectionInfo
        if (info == null || info.networkId == -1 && info.rssi <= -127) return listOf("Stato" to "Non collegato")
        return listOf(
            "Rete" to info.ssid.orEmpty().trim('"').replace("<unknown ssid>", "Nome nascosto (serve la posizione)"),
            "Segnale" to "${info.rssi} dBm",
            "Velocità collegamento" to "${info.linkSpeed} Mbit/s"
        )
    }

    private fun usb(ctx: Context): List<Pair<String, String>> {
        val state = ctx.registerReceiver(null, IntentFilter("android.hardware.usb.action.USB_STATE"))
        val names = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.inetAddresses.hasMoreElements() }.map { it.name }
        }.getOrDefault(emptyList())
        fun any(vararg start: String) = names.any { n -> start.any { n.startsWith(it) } }
        return listOf(
            "Cavo USB" to if (state?.getBooleanExtra("connected", false) == true) "Collegato a un computer o modem" else "Non collegato ai dati",
            "Tethering USB" to if (any("rndis", "ncm", "usb")) "Attivo" else "Spento",
            "Hotspot Wi-Fi" to if (any("ap", "swlan", "softap")) "Attivo" else "Spento",
            "Tethering Bluetooth" to if (any("bt-pan")) "Attivo" else "Spento"
        )
    }

    private fun address(ctx: Context): List<Pair<String, String>> {
        val c = ctx.getSystemService(ConnectivityManager::class.java)
        val active = c.activeNetwork
        val capabilities = c.getNetworkCapabilities(active)
        val link: LinkProperties? = c.getLinkProperties(active)
        val gateway = link?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        return listOf(
            "Collegamento" to transport(capabilities).ifEmpty { "Nessuno" },
            "Internet" to if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) "Funziona" else "Non verificato",
            "Indirizzi IP" to addresses().joinToString("\n").ifEmpty { missing },
            "Gateway" to (gateway ?: missing),
            "DNS" to link?.dnsServers?.joinToString("\n") { it.hostAddress.orEmpty() }.orEmpty().ifEmpty { missing },
            "Interfaccia" to (link?.interfaceName ?: missing)
        )
    }

    private fun traffic(ctx: Context): List<Pair<String, String>> {
        val list = mutableListOf(
            "Dall'accensione, rete mobile" to "↓ ${bytesText(TrafficStats.getMobileRxBytes())}  ↑ ${bytesText(TrafficStats.getMobileTxBytes())}",
            "Dall'accensione, totale" to "↓ ${bytesText(TrafficStats.getTotalRxBytes())}  ↑ ${bytesText(TrafficStats.getTotalTxBytes())}"
        )
        if (Build.VERSION.SDK_INT < 29 || !hasUsageAccess(ctx)) {
            list += "Oggi e mese" to "Serve il permesso \"Utilizzo delle app\""
            return list
        }
        val stats = ctx.getSystemService(NetworkStatsManager::class.java)
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        fun total(type: Int, from: Long) = runCatching {
            val b = stats.querySummaryForDevice(type, null, from, System.currentTimeMillis())
            bytesText(b.rxBytes + b.txBytes)
        }.getOrDefault(missing)
        @Suppress("DEPRECATION") val types = listOf("mobile" to ConnectivityManager.TYPE_MOBILE, "Wi-Fi" to ConnectivityManager.TYPE_WIFI)
        types.forEach { list += "Oggi, ${it.first}" to total(it.second, start.timeInMillis) }
        start.set(Calendar.DAY_OF_MONTH, 1)
        types.forEach { list += "Questo mese, ${it.first}" to total(it.second, start.timeInMillis) }
        return list
    }

    fun sections(ctx: Context): JSONArray = JSONArray(
        listOf(
            "Rete mobile 4G/5G" to { mobile(ctx) }, "Wi-Fi" to { wifi(ctx) }, "Indirizzi" to { address(ctx) },
            "USB e tethering" to { usb(ctx) }, "Traffico dati" to { traffic(ctx) }
        ).map { (title, list) -> rows(title, runCatching(list).getOrDefault(listOf("Stato" to missing))) }
    )

    private fun ping(host: String): String {
        if (!Regex("[A-Za-z0-9.:-]{1,100}").matches(host) || host.startsWith("-")) return "Indirizzo non valido"
        val p = ProcessBuilder("/system/bin/ping", "-c", "4", "-W", "2", host).redirectErrorStream(true).start()
        if (!p.waitFor(15, TimeUnit.SECONDS)) {
            p.destroy()
            return "Nessuna risposta da $host"
        }
        return p.inputStream.bufferedReader().readText().take(2000).ifEmpty { "Nessuna risposta da $host" }
    }

    private fun internet(): String {
        val from = System.currentTimeMillis()
        return runCatching {
            val c = URL("https://connectivitycheck.gstatic.com/generate_204").openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 5000
            val code = c.responseCode
            c.disconnect()
            if (code == 204) "Internet funziona (risposta in ${System.currentTimeMillis() - from} ms)"
            else "Risposta inattesa ($code): forse una pagina di accesso"
        }.getOrDefault("Internet non raggiungibile")
    }

    /** Scarica fino a 10 MB (o per 15 secondi) e misura la velocità. */
    private fun speed(): String = runCatching {
        val c = URL("https://speed.cloudflare.com/__down?bytes=10000000").openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 8000
        var total = 0L
        val from = System.nanoTime()
        c.inputStream.use { input ->
            val buffer = ByteArray(1 shl 16)
            while (System.nanoTime() - from < 15_000_000_000L) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
            }
        }
        c.disconnect()
        val seconds = (System.nanoTime() - from) / 1e9
        String.format(java.util.Locale.ITALY, "Download: %.1f Mbit/s (%s in %.1f s)", total * 8 / seconds / 1e6, bytesText(total), seconds)
    }.getOrDefault("Test non riuscito")

    fun handle(ctx: Context, r: Request): Response = when (r.method to r.path) {
        "GET" to "/api/net" -> Response.json(JSONObject().put("sections", sections(ctx)).put("history", netHistory.all(ctx)).toString())
        "POST" to "/api/net/ping" -> Response.text(200, ping(r.query["host"].orEmpty().trim()))
        "POST" to "/api/net/test" -> Response.text(200, internet())
        "POST" to "/api/net/speed" -> Response.text(200, speed())
        else -> Response.text(404, "Non trovato")
    }
}
