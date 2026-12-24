package com.marco.mlcontrol

import android.app.NotificationManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Comandi da remoto: torcia, vibrazione, volume e messaggi. */
class Commands(private val ctx: Context) {
    private val cameras = ctx.getSystemService(CameraManager::class.java)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var voice: TextToSpeech? = null
    private var messages = 100
    @Volatile private var torch = false

    private val streams = listOf(
        Triple("ring", "Suoneria", AudioManager.STREAM_RING),
        Triple("music", "Musica e video", AudioManager.STREAM_MUSIC),
        Triple("alarm", "Sveglia", AudioManager.STREAM_ALARM)
    )

    private val watcher = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == flash()) torch = enabled
        }
    }

    init {
        cameras.registerTorchCallback(watcher, main)
    }

    private fun flash(): String? = cameras.cameraIdList.firstOrNull {
        cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    }

    fun handle(r: Request): Response {
        val op = r.method to r.path.removePrefix("/api/cmd/")
        return when (op) {
            "GET" to "state" -> Response.json(state())
            "GET" to "update" -> Response.json(RemoteUpdate.status(ctx))
            "POST" to "update" -> RemoteUpdate.start(ctx)?.let { Response.text(409, it) } ?: Response.text(200, "ok")
            "POST" to "torch" -> {
                val id = flash() ?: return Response.text(404, "Nessun flash")
                cameras.setTorchMode(id, r.query["on"] == "1")
                Response.text(200, "ok")
            }
            "POST" to "vibrate" -> {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Vibrator::class.java).vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 600, 300, 600, 300, 600), -1),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                )
                Response.text(200, "ok")
            }
            "POST" to "volume" -> {
                val stream = streams.firstOrNull { it.first == r.query["stream"] } ?: return Response.text(404, "Volume sconosciuto")
                val value = r.query["value"]?.toIntOrNull() ?: return Response.text(400, "Valore mancante")
                val done = runCatching {
                    audio.setStreamVolume(stream.third, value.coerceIn(0, audio.getStreamMaxVolume(stream.third)), 0)
                }
                if (done.isSuccess) Response.text(200, "ok")
                else Response.text(409, "Il telefono non lo permette (Non disturbare attivo?)")
            }
            "POST" to "message" -> {
                val text = r.query["text"].orEmpty().trim().take(500)
                if (text.isEmpty()) return Response.text(400, "Messaggio vuoto")
                show(text)
                if (r.query["speak"] == "1") main.post { speak(text) }
                Response.text(200, "ok")
            }
            else -> Response.text(404, "Non trovato")
        }
    }

    private fun state(): String {
        val volumes = streams.map { (id, name, stream) ->
            JSONObject().put("id", id).put("name", name)
                .put("value", audio.getStreamVolume(stream)).put("max", audio.getStreamMaxVolume(stream))
        }
        return JSONObject().put("torch", torch).put("volumes", JSONArray(volumes)).toString()
    }

    private fun show(text: String) {
        ctx.getSystemService(NotificationManager::class.java)
            .notify(messages++, notification(ctx, "Messaggi", "Messaggio da remoto", text, high = true))
    }

    private fun speak(text: String) {
        voice?.shutdown()
        voice = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                voice?.language = Locale.ITALY
                voice?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "messaggio")
            }
        }
    }

    fun release() {
        cameras.unregisterTorchCallback(watcher)
        voice?.shutdown()
        voice = null
    }
}
