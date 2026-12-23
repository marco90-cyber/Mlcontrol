package com.marco.mlcontrol

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class BadKey : Exception("Chiave errata")

/** Chiamata al telefono controllato. Va usata fuori dal thread principale. */
fun call(ctx: Context, path: String, post: Boolean = false): String = callBytes(ctx, path, post).toString(Charsets.UTF_8)

fun callBytes(ctx: Context, path: String, post: Boolean = false): ByteArray {
    val host = prefs(ctx).getString("host", "").orEmpty()
    val c = URL("http://$host:$PORT$path").openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 5000
        c.readTimeout = 10000
        c.instanceFollowRedirects = false
        c.setRequestProperty("X-Key", prefs(ctx).getString("remoteKey", "").orEmpty())
        if (post) c.requestMethod = "POST"
        if (c.responseCode == 401) throw BadKey()
        if (c.responseCode != 200) {
            error(c.errorStream?.bufferedReader()?.readText()?.take(200) ?: "Errore ${c.responseCode}")
        }
        return c.inputStream.readBytes()
    } finally {
        c.disconnect()
    }
}

/** Controlla ogni 30 secondi se ci sono avvisi nuovi e li mostra come notifiche. */
class ClientService : Service() {
    companion object {
        val running = mutableStateOf(false)
    }

    private var timer: ScheduledExecutorService? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = notification(this, "Ricezione avvisi", "MLControl", "In ascolto degli avvisi")
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(2, note)
        if (timer == null) {
            timer = Executors.newSingleThreadScheduledExecutor().apply {
                scheduleWithFixedDelay({ runCatching { poll() } }, 0, 30, TimeUnit.SECONDS)
            }
        }
        running.value = true
        return START_STICKY
    }

    private fun poll() {
        val alerts = JSONObject(call(this, "/api/info")).getJSONArray("alerts")
        val seen = prefs(this).getLong("seen", -1)
        var newest = seen.coerceAtLeast(0)
        for (i in 0 until alerts.length()) {
            val a = alerts.getJSONObject(i)
            val id = a.getLong("id")
            // al primo collegamento non notifica quelli vecchi
            if (seen >= 0 && id > seen) {
                getSystemService(NotificationManager::class.java).notify(
                    id.toInt(), notification(this, "Avvisi", "Avviso dal telefono", a.getString("text"), high = true)
                )
            }
            newest = maxOf(newest, id)
        }
        prefs(this).edit().putLong("seen", newest).apply()
    }

    override fun onDestroy() {
        timer?.shutdownNow()
        timer = null
        running.value = false
        super.onDestroy()
    }
}
