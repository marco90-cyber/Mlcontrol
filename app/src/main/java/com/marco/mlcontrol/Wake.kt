package com.marco.mlcontrol

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Camera e microfono si possono riattivare solo mentre l'app è visibile. Con il permesso
 * "Mostra sopra altre app" il server apre per un attimo questa schermata trasparente.
 */
class WakeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching { startForegroundService(Intent(this, ServerService::class.java)) }
        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2000)
    }
}

/** Chiede di riattivare e aspetta fino a 6 secondi. Va chiamata fuori dal thread principale. */
fun wakeApp(ctx: Context, ready: () -> Boolean): Boolean {
    if (ready()) return true
    if (!Settings.canDrawOverlays(ctx)) return false
    runCatching { ctx.startActivity(Intent(ctx, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    repeat(60) {
        if (ready()) return true
        Thread.sleep(100)
    }
    return ready()
}
