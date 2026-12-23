package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject

fun hasCamera(ctx: Context) = granted(ctx, Manifest.permission.CAMERA)

/** Fotocamera accesa solo mentre qualcuno guarda: si chiude dopo 5 secondi senza richieste. */
class Camera(private val ctx: Context, private val watching: (Boolean) -> Unit) {
    private val manager = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    private var current: String? = null
    private var session = 0
    @Volatile private var latest: ByteArray? = null
    @Volatile private var asked = 0L

    /** Il server ha il permesso di usare la fotocamera in questo momento. */
    @Volatile var ready = false

    private val idle = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - asked > 5000) close()
            else handler.postDelayed(this, 1000)
        }
    }

    fun handle(r: Request): Response {
        if (!prefs(ctx).getBoolean("camera", false)) return Response.text(403, "Fotocamera spenta sul telefono")
        if (!hasCamera(ctx)) return Response.text(403, "Manca il permesso per la fotocamera sul telefono")
        if (!ready) return Response.text(409, "Apri MLControl sul telefono per riattivare la fotocamera")
        return when (r.path) {
            "/api/camera/list" -> Response.json(list())
            "/api/camera/frame" -> {
                val id = r.query["id"].orEmpty()
                if (id !in manager.cameraIdList) return Response.text(404, "Fotocamera non trovata")
                val jpeg = frame(id) ?: return Response.text(503, "Fotocamera non disponibile")
                Response(200, "image/jpeg", emptyMap(), jpeg)
            }
            else -> Response.text(404, "Non trovato")
        }
    }

    private fun list(): String {
        val cameras = manager.cameraIdList.map { id ->
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            val name = when (facing) {
                CameraCharacteristics.LENS_FACING_BACK -> "Posteriore"
                CameraCharacteristics.LENS_FACING_FRONT -> "Anteriore"
                else -> "Esterna"
            }
            JSONObject().put("id", id).put("name", "$name ($id)")
        }
        return JSONArray(cameras).toString()
    }

    private fun frame(id: String): ByteArray? {
        asked = SystemClock.elapsedRealtime()
        synchronized(this) { if (current != id) open(id) }
        val end = SystemClock.elapsedRealtime() + 5000
        while (latest == null && current == id && SystemClock.elapsedRealtime() < end) Thread.sleep(50)
        return latest
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    @Synchronized
    private fun open(id: String) {
        close()
        val mine = ++session
        runCatching {
            val info = manager.getCameraCharacteristics(id)
            val sizes = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(ImageFormat.JPEG)
            val size = sizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height }
                ?: sizes.minByOrNull { it.width * it.height } ?: Size(640, 480)
            val images = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
            images.setOnImageAvailableListener({ source ->
                runCatching {
                    source.acquireLatestImage()?.use { image ->
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                        if (mine == session) latest = bytes
                    }
                }
            }, handler)
            reader = images
            current = id
            watching(true)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    synchronized(this@Camera) {
                        if (mine != session) { camera.close(); return }
                        device = camera
                        runCatching {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(images.surface)
                                set(CaptureRequest.JPEG_QUALITY, 70.toByte())
                                set(CaptureRequest.JPEG_ORIENTATION, info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0)
                            }.build()
                            camera.createCaptureSession(listOf(images.surface), object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    runCatching { s.setRepeatingRequest(request, null, handler) }
                                }
                                override fun onConfigureFailed(s: CameraCaptureSession) = close()
                            }, handler)
                        }.onFailure { close() }
                    }
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (mine == session) close() }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); if (mine == session) close() }
            }, handler)
            handler.postDelayed(idle, 1000)
        }.onFailure { close() }
    }

    @Synchronized
    fun close() {
        session++
        handler.removeCallbacks(idle)
        runCatching { device?.close() }
        runCatching { reader?.close() }
        device = null
        reader = null
        latest = null
        if (current != null) watching(false)
        current = null
    }

    fun release() {
        close()
        thread.quitSafely()
    }
}
