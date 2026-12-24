package com.marco.mlcontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Riavvia il server dopo l'accensione o un aggiornamento, se l'avvio automatico è attivo. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = prefs(context)
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && p.getBoolean("restart", false)
        p.edit().remove("restart").apply()
        if (p.getString("mode", null) != "server" || !(updated || p.getBoolean("autostart", false))) return
        runCatching {
            context.startForegroundService(
                Intent(context, ServerService::class.java).putExtra(ServerService.FROM_BOOT, true)
            )
        }
    }
}
