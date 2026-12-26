package com.marco.mlcontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Servizio di Accessibilità: fa le schermate e ripete i tocchi mandati da remoto. */
class ScreenService : AccessibilityService() {
    companion object {
        @Volatile var instance: ScreenService? = null

        fun enabled(ctx: Context) = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().contains(ctx.packageName + "/")
    }

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var last: ByteArray? = null
    private var lastAt = 0L

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        executor.shutdown()
        super.onDestroy()
    }

    /** Schermata ridotta in JPEG; Android ne concede circa tre al secondo. */
    @Synchronized
    fun frame(): ByteArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        // si aspetta invece di rimandare la schermata già data
        val wait = lastAt + 340 - SystemClock.elapsedRealtime()
        if (wait > 0) Thread.sleep(wait)
        lastAt = SystemClock.elapsedRealtime()
        val done = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, executor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                runCatching {
                    val buffer = screenshot.hardwareBuffer
                    Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)?.let {
                        val small = Bitmap.createScaledBitmap(it, 540, it.height * 540 / it.width, true)
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 55, out)
                        last = out.toByteArray()
                    }
                    buffer.close()
                }
                done.countDown()
            }

            override fun onFailure(errorCode: Int) {
                done.countDown()
            }
        })
        done.await(3, TimeUnit.SECONDS)
        return last
    }

    /** Tocco o trascinamento; le coordinate vanno da 0 a 1. */
    @Suppress("DEPRECATION")
    fun touch(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val size = Point()
        getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(size)
        fun x(v: Float) = v.coerceIn(0f, 1f) * (size.x - 1)
        fun y(v: Float) = v.coerceIn(0f, 1f) * (size.y - 1)
        val path = Path().apply {
            moveTo(x(x1), y(y1))
            if (x1 != x2 || y1 != y2) lineTo(x(x2), y(y2))
        }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        return dispatchGesture(gesture, null, null)
    }

    fun type(text: String): Boolean {
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}

@Suppress("DEPRECATION")
fun wakeScreen(ctx: Context) {
    ctx.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "mlcontrol:screen")
        .acquire(15000)
}

/** Comandi dello schermo da remoto. */
object ScreenApi {
    private val main = Handler(Looper.getMainLooper())
    private var hide: Runnable? = null

    /** Notifica sul telefono finché qualcuno guarda lo schermo. */
    private fun showWatching(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        synchronized(this) {
            val old = hide
            if (old != null) main.removeCallbacks(old)
            else nm.notify(6, notification(ctx, "Schermo", "Schermo visto da remoto", "Qualcuno sta guardando con la tua chiave"))
            val end = Runnable {
                nm.cancel(6)
                synchronized(this) { hide = null }
            }
            hide = end
            main.postDelayed(end, 6000)
        }
    }

    fun handle(ctx: Context, r: Request): Response {
        if (!prefs(ctx).getBoolean("screen", false)) return Response.text(403, "Schermo da remoto spento sul telefono")
        if (Build.VERSION.SDK_INT < 30) return Response.text(403, "Serve Android 11 o successivo")
        val service = ScreenService.instance ?: return Response.text(403, "Sul telefono attiva MLControl in Accessibilità")
        fun num(name: String) = r.query[name]?.toFloatOrNull() ?: 0f
        fun done(ok: Boolean) = if (ok) Response.text(200, "ok") else Response.text(409, "Non riuscito")
        return when (r.method to r.path.removePrefix("/api/screen/")) {
            "GET" to "frame" -> {
                showWatching(ctx)
                val jpeg = ProjectionService.instance?.frame() ?: service.frame() ?: return Response.text(503, "Schermata non disponibile")
                Response(200, "image/jpeg", emptyMap(), jpeg)
            }
            "POST" to "tap" -> done(service.touch(num("x"), num("y"), num("x"), num("y"), if (r.query["long"] == "1") 700 else 60))
            "POST" to "swipe" -> done(
                service.touch(num("x1"), num("y1"), num("x2"), num("y2"), (r.query["ms"]?.toLongOrNull() ?: 300).coerceIn(80, 1500))
            )
            "POST" to "key" -> done(
                service.performGlobalAction(
                    when (r.query["k"]) {
                        "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                        "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                        "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                        "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                        "quick" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                        "power" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
                        "lock" -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
                            else return Response.text(404, "Serve Android 9")
                        else -> return Response.text(404, "Tasto sconosciuto")
                    }
                )
            )
            "POST" to "text" ->
                if (service.type(r.query["t"].orEmpty())) Response.text(200, "ok")
                else Response.text(409, "Tocca prima un campo di testo")
            "POST" to "fast" ->
                if (r.query["on"] == "0") {
                    ctx.stopService(Intent(ctx, ProjectionService::class.java))
                    Response.text(200, "Schermo normale")
                } else if (ProjectionService.instance != null) Response.text(200, "Schermo fluido già attivo")
                else {
                    wakeScreen(ctx)
                    if (askProjection(service)) Response.text(200, "Ora tocca la conferma che vedi sullo schermo (Avvia / Intero schermo)")
                    else Response.text(409, "Conferma non aperta")
                }
            "POST" to "wake" -> { wakeScreen(ctx); Response.text(200, "ok") }
            else -> Response.text(404, "Non trovato")
        }
    }
}
