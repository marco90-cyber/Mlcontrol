package com.marco.mlcontrol

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.mutableStateOf

fun notification(ctx: Context, channel: String, title: String, text: String, high: Boolean = false): Notification {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(channel, channel,
        if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW))
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_fg).setContentTitle(title)
        .setContentText(text).setContentIntent(open).setAutoCancel(high).build()
}

/** Modalità "Questo telefono": server web, avvisi e suoneria. La notifica resta sempre visibile. */
class ServerService : Service() {
    companion object {
        val running = mutableStateOf(false)
        val ringing = mutableStateOf(false)
        const val STOP_RING = "stopRing"
        const val FROM_BOOT = "fromBoot"
        @Volatile var startedAt = 0L
    }

    private val main = Handler(Looper.getMainLooper())
    private var server: WebServer? = null
    private var camera: Camera? = null
    private var mic: Mic? = null
    private var commands: Commands? = null
    private var netWatch: NetWatch? = null
    private var guard: Guard? = null
    private var useCamera = false
    private var useMic = false
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var player: MediaPlayer? = null
    private var oldVolume = 0

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = checkPlace(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Richiesto sotto Android 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private var lowSent = false
    private var fullSent = false
    private var hotSent = false
    private var spaceSent = false
    private var network: String? = null
    private var place: Location? = null

    private val checks = object : Runnable {
        override fun run() {
            runCatching { check() }
            main.postDelayed(this, 30000)
        }
    }

    private fun check() {
        val b = battery(this)
        if (b.level <= 20 && !b.charging && !lowSent && alertOn(this, "battery")) { lowSent = true; Alerts.add(this, "Batteria scarica: ${b.level}%") }
        if (b.level > 30) lowSent = false
        if (b.full && b.charging && !fullSent && alertOn(this, "battery")) { fullSent = true; Alerts.add(this, "Batteria carica") }
        if (b.level < 95) fullSent = false
        if (b.temp >= 43 && !hotSent && alertOn(this, "heat")) { hotSent = true; Alerts.add(this, "Telefono surriscaldato: ${b.temp.toInt()} °C") }
        if (b.temp < 40) hotSent = false
        val (free, total) = storage()
        if (free < total / 10 && !spaceSent && alertOn(this, "space")) { spaceSent = true; Alerts.add(this, "Memoria quasi piena") }
        if (free > total / 8) spaceSent = false
        val now = networkType(this)
        if (network != null && network != now && alertOn(this, "network")) Alerts.add(this, "Rete cambiata: $network → $now")
        network = now
    }

    private fun checkPlace(location: Location) {
        if (location.accuracy > 200) return
        val old = place
        if (old == null) place = location
        else if (old.distanceTo(location) > 500 && alertOn(this, "place")) {
            Alerts.add(this, "Il telefono si è spostato di ${old.distanceTo(location).toInt()} m")
            place = location
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP_RING) {
            stopRing()
            if (server == null) stopSelf()
            return START_NOT_STICKY
        }
        // all'accensione la posizione si può usare solo col permesso "Consenti sempre"
        val fromBoot = intent?.getBooleanExtra(FROM_BOOT, false) == true
        val place = if (fromBoot) hasBackgroundLocation(this) else hasLocation(this)
        // la fotocamera si può attivare solo con l'app aperta, non all'accensione
        useCamera = !fromBoot && prefs(this).getBoolean("camera", false) && hasCamera(this)
        useMic = !fromBoot && prefs(this).getBoolean("mic", false) && hasMic(this)
        goForeground(place, useCamera, useMic)
        if (useCamera) camera?.ready = true
        if (useMic) mic?.ready = true
        if (server != null) {
            // app riaperta: aggiunge la posizione se all'accensione mancava
            if (place) watchLocation()
            return START_NOT_STICKY
        }
        if (!startServer()) {
            serverEvents.add(this, "Avvio non riuscito: porta $PORT occupata")
            stopSelf()
            return START_NOT_STICKY
        }
        startedAt = System.currentTimeMillis()
        serverEvents.add(this, if (fromBoot) "Server avviato all'accensione o dopo un aggiornamento" else "Server avviato")
        running.value = true
        keepAwake()
        if (place) watchLocation()
        main.post(checks)
        main.post(sampler)
        return START_NOT_STICKY
    }

    private fun startServer(): Boolean {
        val browser = FileBrowser(this)
        val eye = Camera(this, ::showWatching).apply { ready = useCamera }
        val ear = Mic(this, ::showListening).apply { ready = useMic }
        val remote = Commands(this)
        val watchman = Guard(this, eye, ear)
        val web = WebServer(
            { accessKey(this) },
            { snapshot(this).toString() },
            { on -> main.post { if (on) startRing() else stopRing() } },
            browser::handle,
            eye::handle,
            remote::handle,
            ear::handle,
            { AccessLog.all(this).toString() },
            { r ->
                when {
                    r.path.startsWith("/api/net") -> Net.handle(this, r)
                    r.path.startsWith("/api/screen") -> ScreenApi.handle(this, r)
                    r.path.startsWith("/api/apps") -> Apps.handle(this, r)
                    r.path.startsWith("/api/guard") -> watchman.handle(r)
                    else -> Center.handle(this, r) { main.postDelayed({ restartServer() }, 1000) }
                }
            },
            { ip, method, path, query, ok -> AccessLog.request(this, ip, method, path, query, ok) }
        )
        camera = eye
        mic = ear
        commands = remote
        if (runCatching { web.start() }.isFailure) {
            web.stop()
            stopServer()
            return false
        }
        server = web
        netWatch = NetWatch(this).apply { start() }
        guard = watchman.apply { start() }
        return true
    }

    private fun stopServer() {
        guard?.stop()
        guard = null
        netWatch?.stop()
        netWatch = null
        server?.stop()
        server = null
        camera?.release()
        camera = null
        mic?.release()
        mic = null
        commands?.release()
        commands = null
    }

    /** Riavvia solo il servizio web: la notifica e i permessi restano com'erano. */
    private fun restartServer() {
        if (server == null) return
        stopServer()
        if (startServer()) {
            startedAt = System.currentTimeMillis()
            serverEvents.add(this, "Servizio riavviato")
        } else {
            serverEvents.add(this, "Riavvio non riuscito, riprovo")
            main.postDelayed({ if (running.value && server == null) startServer() }, 3000)
        }
    }

    private fun showWatching(on: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        if (on) nm.notify(3, notification(this, "Fotocamera", "Fotocamera in uso da remoto", "Qualcuno sta guardando con la tua chiave", high = true))
        else nm.cancel(3)
    }

    private fun showListening(on: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        if (on) nm.notify(4, notification(this, "Microfono", "Microfono in ascolto da remoto", "Qualcuno sta ascoltando con la tua chiave", high = true))
        else nm.cancel(4)
    }

    private fun goForeground(withLocation: Boolean, withCamera: Boolean, withMic: Boolean) {
        val note = notification(this, "Accesso remoto", "MLControl attivo", "Questo telefono è visibile con la chiave di accesso")
        var type = 0
        if (Build.VERSION.SDK_INT >= 34) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (Build.VERSION.SDK_INT >= 29 && withLocation) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (Build.VERSION.SDK_INT >= 30 && withCamera) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (Build.VERSION.SDK_INT >= 30 && withMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (Build.VERSION.SDK_INT >= 29 && type != 0) startForeground(1, note, type) else startForeground(1, note)
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun keepAwake() {
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mlcontrol:server").apply { acquire() }
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mlcontrol:server").apply { acquire() }
    }

    @SuppressLint("MissingPermission")
    private fun watchLocation() {
        if (!hasLocation(this)) return
        val lm = getSystemService(LocationManager::class.java)
        for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            runCatching { lm.requestLocationUpdates(provider, 60000L, 25f, listener, Looper.getMainLooper()) }
        }
    }

    private val autoStop = Runnable { stopRing() }

    private val sampler = object : Runnable {
        override fun run() {
            Metrics.sample()
            main.postDelayed(this, 5000)
        }
    }

    private fun startRing() {
        if (player != null) return
        val audio = getSystemService(AudioManager::class.java)
        oldVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(this@ServerService, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull() ?: return
        ringing.value = true
        main.postDelayed(autoStop, 30000)
    }

    private fun stopRing() {
        main.removeCallbacks(autoStop)
        val p = player ?: return
        runCatching { p.stop() }
        p.release()
        player = null
        ringing.value = false
        runCatching { getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0) }
    }

    override fun onDestroy() {
        stopRing()
        main.removeCallbacks(checks)
        main.removeCallbacks(sampler)
        if (running.value) serverEvents.add(this, "Server fermato")
        stopServer()
        stopService(Intent(this, ProjectionService::class.java))
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(listener) }
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        running.value = false
        super.onDestroy()
    }
}
