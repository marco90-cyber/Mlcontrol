package com.marco.mlcontrol

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Aggiornamento avviato da remoto: scarica l'ultima release e la installa.
 * Da Android 12 un'app che aggiorna se stessa non richiede la conferma sul telefono.
 */
object RemoteUpdate {
    @Volatile var message = ""
    @Volatile private var busy = false

    fun status(ctx: Context): String = JSONObject()
        .put("version", AppUpdate.installedName(ctx))
        .put("message", message)
        .toString()

    /** Restituisce il motivo se non si può fare, altrimenti avvia e restituisce null. */
    @Synchronized
    fun start(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 31) return "Serve Android 12 o successivo"
        if (!AppUpdate.canInstall(ctx)) return "Sul telefono va permesso a MLControl di installare app (scheda Server, Permessi)"
        if (busy) return null
        busy = true
        message = "Controllo aggiornamenti…"
        val app = ctx.applicationContext
        Thread {
            try {
                run(app)
            } catch (e: Exception) {
                message = "Aggiornamento non riuscito: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }.start()
        return null
    }

    private fun run(ctx: Context) {
        AppUpdate.check(ctx)
        val end = System.currentTimeMillis() + 10 * 60000
        while (System.currentTimeMillis() < end) {
            when (val s = AppUpdate.state) {
                is AppUpdate.State.Available, is AppUpdate.State.Paused -> AppUpdate.download(ctx)
                is AppUpdate.State.Downloading -> message = "Scarico: " + AppUpdate.progressText(s.done, s.total)
                is AppUpdate.State.Ready -> return install(ctx, s.file)
                is AppUpdate.State.UpToDate -> { message = "Hai già l'ultima versione"; return }
                is AppUpdate.State.Failed -> { message = s.message; return }
                else -> {}
            }
            Thread.sleep(1000)
        }
        message = "Tempo scaduto"
    }

    private fun install(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT < 31) return
        message = "Installo: il server si riavvia tra poco"
        // il server deve ripartire anche se l'avvio automatico è spento
        prefs(ctx).edit().putBoolean("restart", true).commit()
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, InstallReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            session.commit(result.intentSender)
        }
    }
}

/** Esito dell'installazione, se non è andata subito a buon fine. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        prefs(context).edit().remove("restart").apply()
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            RemoteUpdate.message = "Installazione non riuscita: " +
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
            return
        }
        RemoteUpdate.message = "Android chiede la conferma sul telefono"
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        val open = PendingIntent.getActivity(context, 5, confirm, PendingIntent.FLAG_IMMUTABLE)
        val note = notification(context, "Aggiornamenti", "Conferma l'aggiornamento", "Tocca per installare", high = true)
        note.contentIntent = open
        context.getSystemService(NotificationManager::class.java).notify(5, note)
    }
}
