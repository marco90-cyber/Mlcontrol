package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

const val MIC_RATE = 16000

fun hasMic(ctx: Context) = granted(ctx, Manifest.permission.RECORD_AUDIO)

/** Audio dal vivo (PCM a 16 bit, mono): registra solo finché qualcuno ascolta. */
class Mic(private val ctx: Context, private val listening: (Boolean) -> Unit) {
    private val busy = AtomicBoolean(false)
    @Volatile var ready = false
    val inUse get() = busy.get()
    @Volatile private var closed = false

    private fun allowed() = !closed && prefs(ctx).getBoolean("mic", false) && hasMic(ctx)

    fun handle(): Response {
        if (!prefs(ctx).getBoolean("mic", false)) return Response.text(403, "Microfono spento sul telefono")
        if (!hasMic(ctx)) return Response.text(403, "Manca il permesso per il microfono sul telefono")
        if (!wakeApp(ctx) { ready }) return Response.text(409, "Apri MLControl sul telefono per riattivare il microfono")
        if (busy.get()) return Response.text(409, "Qualcuno sta già ascoltando")
        return Response(200, "application/octet-stream", emptyMap(), null, ::stream)
    }

    @SuppressLint("MissingPermission")
    private fun stream(out: OutputStream) {
        if (!busy.compareAndSet(false, true)) return
        var record: AudioRecord? = null
        try {
            val min = AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(
                MediaRecorder.AudioSource.MIC, MIC_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, MIC_RATE)
            )
            record = r
            r.startRecording()
            listening(true)
            val buffer = ByteArray(3200)
            while (allowed()) {
                val n = r.read(buffer, 0, buffer.size)
                if (n <= 0) break
                out.write(buffer, 0, n)
                out.flush()
            }
        } finally {
            runCatching { record?.stop() }
            record?.release()
            listening(false)
            busy.set(false)
        }
    }

    fun release() {
        closed = true
    }
}
