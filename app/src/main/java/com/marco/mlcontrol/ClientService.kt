package com.marco.mlcontrol

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class BadKey : Exception("Chiave errata")

/** Chiamata al telefono controllato. Va usata fuori dal thread principale. */
fun call(ctx: Context, path: String, post: Boolean = false): String = callBytes(ctx, path, post).toString(Charsets.UTF_8)

fun callBytes(ctx: Context, path: String, post: Boolean = false): ByteArray {
    val c = openServer(ctx, path, post)
    try {
        if (c.responseCode == 401) throw BadKey()
        if (c.responseCode != 200) {
            error(c.errorStream?.bufferedReader()?.readText()?.take(200) ?: "Errore ${c.responseCode}")
        }
        return c.inputStream.readBytes()
    } finally {
        c.disconnect()
    }
}

/** Si collega al telefono scelto; se un indirizzo non risponde prova l'altro (casa o Tailscale). */
fun openServer(ctx: Context, path: String, post: Boolean = false, setup: (HttpURLConnection) -> Unit = {}): HttpURLConnection {
    val p = prefs(ctx)
    val host = p.getString("host", "").orEmpty()
    val alt = p.getString("alt", "").orEmpty()
    fun make(address: String) = (URL("http://$address:$PORT$path").openConnection() as HttpURLConnection).apply {
        connectTimeout = 4000
        readTimeout = if (listOf("/api/net/", "/api/files/space", "/api/apps").any { path.startsWith(it) }) 60000 else 10000
        instanceFollowRedirects = false
        setRequestProperty("X-Key", p.getString("remoteKey", "").orEmpty())
        if (post) requestMethod = "POST"
        setup(this)
    }
    val first = make(host)
    return try {
        first.apply { connect() }
    } catch (e: IOException) {
        if (alt.isEmpty()) throw e
        val second = make(alt).apply { connect() }
        p.edit().putString("host", alt).putString("alt", host).apply()
        second
    }
}

/**
 * Riceve gli avvisi. Tiene aperta una richiesta a cui MlServer risponde appena c'è un avviso, così
 * tra uno e l'altro il telefono può dormire. Una sveglia ogni tanto controlla che il server risponda.
 */
class ClientService : Service() {
    companion object {
        val running = mutableStateOf(false)
        /** Ultima risposta del server (ora di sistema), 0 se non ancora. */
        val contact = mutableLongStateOf(0L)
        val problem = mutableStateOf("")

        private const val CHECK = "check"
        private const val WAIT = 120
        private const val EVERY = 5 * 60_000L
        private const val MUTE_ID = 9

        fun wanted(ctx: Context) = prefs(ctx).getBoolean("notify", false)

        fun turn(ctx: Context, on: Boolean) {
            prefs(ctx).edit().putBoolean("notify", on).apply()
            val service = Intent(ctx, ClientService::class.java)
            if (on) ctx.startForegroundService(service) else ctx.stopService(service)
        }
    }

    private val lock = Object()
    private var kicked = false
    @Volatile private var closed = false
    @Volatile private var open: HttpURLConnection? = null
    @Volatile private var lastOk = 0L
    private var worker: Thread? = null
    private var mute = false
    private lateinit var wake: PowerManager.WakeLock

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = kick()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mlcontrol:alerts")
        wake.setReferenceCounted(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = notification(this, "Ricezione avvisi", "MLControl", "In ascolto degli avvisi")
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(2, note)
        if (worker == null) {
            lastOk = SystemClock.elapsedRealtime()
            contact.longValue = 0
            problem.value = ""
            runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network) }
            worker = Thread { loop() }.apply { isDaemon = true; start() }
        } else if (intent?.action == CHECK && SystemClock.elapsedRealtime() - lastOk > (WAIT + 30) * 1000L) {
            // richiesta rimasta appesa a una rete che non c'è più: si riprova da capo
            wake.acquire(40_000)
            val old = open
            Thread { runCatching { old?.disconnect() }; kick() }.start()
        }
        schedule()
        running.value = true
        return START_STICKY
    }

    private fun alarm() = PendingIntent.getService(
        this, 3, Intent(this, ClientService::class.java).setAction(CHECK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun schedule() = getSystemService(AlarmManager::class.java)
        .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY, alarm())

    private fun kick() = synchronized(lock) {
        kicked = true
        lock.notifyAll()
    }

    private fun pause(seconds: Int) = synchronized(lock) {
        if (!kicked && !closed) lock.wait(seconds * 1000L)
        kicked = false
    }

    private fun loop() {
        var failures = 0
        while (!closed) {
            var rest = 0
            try {
                rest = poll()
                failures = 0
            } catch (e: BadKey) {
                problem.value = "Chiave errata"
                lastOk = SystemClock.elapsedRealtime()
                // MlServer blocca chi insiste con una chiave sbagliata
                rest = 300
            } catch (e: Exception) {
                if (closed) return
                failures++
                problem.value = "MlServer non raggiungibile"
                rest = (failures * 5).coerceAtMost(60)
                silent()
            }
            if (rest > 0) pause(rest)
        }
    }

    /** Chiede gli avvisi nuovi e aspetta la risposta. Restituisce i secondi di pausa prima di richiedere. */
    private fun poll(): Int {
        val p = prefs(this)
        val server = p.getLong("current", 0)
        val seen = p.getLong("seen", -1)
        // al primo collegamento si legge solo da che punto partire
        val wait = if (seen < 0) 0 else WAIT
        wake.acquire(30_000)
        val c = openServer(this, "/api/alerts?after=${seen.coerceAtLeast(0)}&wait=$wait") { it.readTimeout = (WAIT + 30) * 1000 }
        open = c
        val answer: JSONObject
        var rest = 0
        try {
            if (closed) return 0
            if (wake.isHeld) wake.release()
            val code = c.responseCode
            wake.acquire(30_000)
            if (code == 401) throw BadKey()
            answer = if (code == 404) {
                // MlServer non aggiornato: si guarda ogni 15 secondi come prima
                rest = 15
                JSONObject(call(this, "/api/info"))
            } else {
                if (code != 200) throw IOException("Errore $code")
                JSONObject(c.inputStream.bufferedReader().readText())
            }
        } finally {
            open = null
            c.disconnect()
        }
        // nel frattempo si può essere passati a un altro telefono
        if (closed || p.getLong("current", 0) != server) return 0
        Servers.learn(this, server, answer)
        val list = answer.getJSONArray("alerts")
        lastOk = SystemClock.elapsedRealtime()
        contact.longValue = System.currentTimeMillis()
        problem.value = ""
        if (mute) {
            mute = false
            manager().notify(MUTE_ID, notification(this, "Avvisi", "MlServer è tornato", "Il server risponde di nuovo", high = true))
        }
        val new = (0 until list.length()).map { list.getJSONObject(it) }.filter { it.getLong("id") > seen }
        if (seen >= 0) show(new)
        p.edit().putLong("seen", maxOf(seen, 0L, new.maxOfOrNull { it.getLong("id") } ?: 0L)).apply()
        if (wake.isHeld) wake.release()
        return rest
    }

    private fun manager() = getSystemService(NotificationManager::class.java)

    private fun show(new: List<JSONObject>) {
        val (urgent, normal) = new.partition { it.optBoolean("urgent") }
        // dopo una lunga assenza non si riempie il telefono: il resto è nella pagina Avvisi
        val shown = if (normal.size > 6) normal.takeLast(5) else normal
        if (shown.size < normal.size) manager().notify(
            8, notification(this, "Avvisi", "Altri ${normal.size - shown.size} avvisi", "Sono arrivati mentre eri scollegato", high = true)
        )
        (shown + urgent).forEach { a ->
            val photo = a.optLong("photo").takeIf { it > 0 }?.let { id -> runCatching { guardPhoto(this, id, true) }.getOrNull() }
            manager().notify(a.getLong("id").toInt(), notification(
                this, if (a.optBoolean("urgent")) URGENT else "Avvisi", if (a.optBoolean("urgent")) "Avviso urgente" else "Avviso dal telefono",
                a.getString("text"), high = true, picture = photo
            ))
        }
    }

    /** Il server tace da qualche minuto: può essersi spento o aver perso la rete. */
    private fun silent() {
        // il tempo passato senza rete su questo telefono non conta
        if (getSystemService(ConnectivityManager::class.java).activeNetwork == null) lastOk = SystemClock.elapsedRealtime()
        if (mute || SystemClock.elapsedRealtime() - lastOk < 4 * 60_000L) return
        // senza indirizzo Tailscale, fuori casa il silenzio è normale
        if (Servers.current(this)?.tail.isNullOrEmpty()) return
        mute = true
        val minutes = (SystemClock.elapsedRealtime() - lastOk) / 60_000
        manager().notify(MUTE_ID, notification(
            this, "Avvisi", "MlServer non risponde", "Da $minutes minuti. Può essere spento, senza rete, o Tailscale è spento su uno dei due telefoni", high = true
        ))
    }

    override fun onDestroy() {
        closed = true
        getSystemService(AlarmManager::class.java).cancel(alarm())
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        val old = open
        Thread { runCatching { old?.disconnect() } }.start()
        kick()
        worker = null
        if (wake.isHeld) wake.release()
        running.value = false
        super.onDestroy()
    }
}

/** Dopo l'accensione o un aggiornamento gli avvisi tornano attivi da soli. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (ClientService.wanted(context) && Servers.current(context) != null) runCatching { ClientService.turn(context, true) }
    }
}
