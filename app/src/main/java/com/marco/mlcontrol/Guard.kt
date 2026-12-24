package com.marco.mlcontrol

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** Sorveglianza: avvisa se la fotocamera vede movimento o il microfono sente rumore. */
class Guard(private val ctx: Context, private val camera: Camera, private val mic: Mic) {
    @Volatile private var closed = false
    private val folder = File(ctx.filesDir, "guard").apply { mkdirs() }

    private fun on(name: String) = prefs(ctx).getBoolean("guard_$name", false)
    private val sens get() = prefs(ctx).getInt("guard_sens", 1).coerceIn(0, 2)
    private val lens get() = prefs(ctx).getString("guard_cam", "0").orEmpty()
    private fun motionOn() = !closed && on("motion") && prefs(ctx).getBoolean("camera", false) && hasCamera(ctx)
    private fun noiseOn() = !closed && on("noise") && prefs(ctx).getBoolean("mic", false) && hasMic(ctx)

    fun start() {
        notice()
        Thread { runCatching { watch() } }.apply { isDaemon = true }.start()
        Thread { listen() }.apply { isDaemon = true }.start()
    }

    fun stop() {
        closed = true
        ctx.getSystemService(NotificationManager::class.java).cancel(7)
    }

    private fun notice() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (on("motion") || on("noise")) nm.notify(7, notification(ctx, "Sorveglianza", "Sorveglianza attiva", "Movimento e rumori generano un avviso"))
        else nm.cancel(7)
    }

    private fun watch() {
        var before: IntArray? = null
        var skip = 3
        var lastAlert = 0L
        var lastWake = 0L
        while (!closed) {
            Thread.sleep(1000)
            val now = System.currentTimeMillis()
            if (!motionOn()) { before = null; skip = 3; continue }
            if (!camera.ready) {
                if (now - lastWake > 60000) { lastWake = now; wakeApp(ctx) { camera.ready } }
                continue
            }
            // mentre qualcuno guarda da remoto la sorveglianza non tocca la fotocamera
            if (camera.watched()) { before = null; skip = 3; continue }
            val jpeg = runCatching { camera.grab(lens) }.getOrNull() ?: continue
            val options = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: continue
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val gray = IntArray(pixels.size) { val c = pixels[it]; ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3 }
            val old = before
            before = gray
            if (skip > 0) { skip--; continue }
            if (old == null || old.size != gray.size) continue
            // toglie il cambio di luce generale, poi conta i punti diversi
            val light = (gray.sum() - old.sum()) / gray.size
            val changed = gray.indices.count { abs(gray[it] - old[it] - light) > 28 }.toFloat() / gray.size
            if (changed > floatArrayOf(0.12f, 0.05f, 0.02f)[sens] && now - lastAlert > 60000) {
                lastAlert = now
                File(folder, "$now.jpg").writeBytes(jpeg)
                photos().drop(30).forEach { File(folder, "$it.jpg").delete() }
                Alerts.add(ctx, "Sorveglianza: movimento rilevato")
            }
        }
    }

    private fun listen() {
        var lastAlert = 0L
        var lastWake = 0L
        while (!closed) {
            Thread.sleep(1000)
            if (!noiseOn() || mic.inUse) continue
            if (!mic.ready) {
                val now = System.currentTimeMillis()
                if (now - lastWake > 60000) { lastWake = now; wakeApp(ctx) { mic.ready } }
                continue
            }
            runCatching { lastAlert = record(lastAlert) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun record(previous: Long): Long {
        var lastAlert = previous
        val min = AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, MIC_RATE))
        try {
            record.startRecording()
            val samples = ShortArray(1600)
            while (noiseOn() && !mic.inUse) {
                val n = record.read(samples, 0, samples.size)
                if (n <= 0) break
                var sum = 0.0
                for (i in 0 until n) sum += samples[i].toDouble() * samples[i]
                val level = 20 * log10(sqrt(sum / n) / 32768 + 1e-9)
                val now = System.currentTimeMillis()
                if (level > doubleArrayOf(-20.0, -30.0, -40.0)[sens] && now - lastAlert > 60000) {
                    lastAlert = now
                    Alerts.add(ctx, "Sorveglianza: rumore rilevato")
                }
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        return lastAlert
    }

    private fun photos(): List<Long> = folder.list().orEmpty().mapNotNull { it.removeSuffix(".jpg").toLongOrNull() }.sortedDescending()

    private fun state() = JSONObject().put("motion", on("motion")).put("noise", on("noise")).put("sens", sens)
        .put("camera", lens).put("cameraOn", prefs(ctx).getBoolean("camera", false)).put("micOn", prefs(ctx).getBoolean("mic", false))
        .put("cameras", JSONArray(camera.list())).put("photos", JSONArray(photos())).toString()

    fun handle(r: Request): Response = when (r.method to r.path) {
        "GET" to "/api/guard" -> Response.json(state())
        "POST" to "/api/guard/set" -> set(r.query)
        "POST" to "/api/guard/clear" -> {
            photos().forEach { File(folder, "$it.jpg").delete() }
            Response.text(200, "ok")
        }
        "GET" to "/api/guard/photo" -> {
            val file = r.query["id"]?.toLongOrNull()?.let { File(folder, "$it.jpg") }
            if (file == null || !file.isFile) Response.text(404, "Foto non trovata")
            else Response(200, "image/jpeg", emptyMap(), file.readBytes())
        }
        else -> Response.text(404, "Non trovato")
    }

    private fun set(query: Map<String, String>): Response {
        if (query["motion"] == "1" && !(prefs(ctx).getBoolean("camera", false) && hasCamera(ctx))) {
            return Response.text(409, "Attiva la fotocamera da remoto sul telefono")
        }
        if (query["noise"] == "1" && !(prefs(ctx).getBoolean("mic", false) && hasMic(ctx))) {
            return Response.text(409, "Attiva il microfono da remoto sul telefono")
        }
        val edit = prefs(ctx).edit()
        query["motion"]?.let { edit.putBoolean("guard_motion", it == "1") }
        query["noise"]?.let { edit.putBoolean("guard_noise", it == "1") }
        query["sens"]?.toIntOrNull()?.let { edit.putInt("guard_sens", it) }
        query["cam"]?.let { edit.putString("guard_cam", it) }
        edit.apply()
        notice()
        return Response.text(200, "ok")
    }
}
