package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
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
    private var capture: CameraCaptureSession? = null
    private var builder: CaptureRequest.Builder? = null
    private var zoom = 1f
    private var exposure = 0
    private var focus = -1f // -1: automatico, 0..1: da lontano a vicino
    private var session = 0
    @Volatile private var latest: ByteArray? = null
    @Volatile private var sent: ByteArray? = null
    @Volatile private var asked = 0L
    @Volatile private var viewed = 0L

    /** Qualcuno ha guardato da remoto negli ultimi secondi. */
    fun watched() = SystemClock.elapsedRealtime() - viewed < 5000

    /** Un fotogramma per la sorveglianza, con le regolazioni di base. */
    fun grab(id: String): ByteArray? {
        if (id !in manager.cameraIdList) return null
        adjust(1f, 0, -1f)
        return frame(id)
    }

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
        if (!wakeApp(ctx) { ready }) return Response.text(409, "Apri MLControl sul telefono per riattivare la fotocamera")
        return when (r.path) {
            "/api/camera/list" -> Response.json(list())
            "/api/camera/frame" -> {
                val id = r.query["id"].orEmpty()
                if (id !in manager.cameraIdList) return Response.text(404, "Fotocamera non trovata")
                viewed = SystemClock.elapsedRealtime()
                adjust(r.query["zoom"]?.toFloatOrNull() ?: 1f, r.query["ev"]?.toIntOrNull() ?: 0, r.query["focus"]?.toFloatOrNull() ?: -1f)
                val jpeg = frame(id) ?: return Response.text(503, "Fotocamera non disponibile")
                Response(200, "image/jpeg", emptyMap(), jpeg)
            }
            else -> Response.text(404, "Non trovato")
        }
    }

    fun list(): String {
        val cameras = manager.cameraIdList.map { id ->
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            val name = when (facing) {
                CameraCharacteristics.LENS_FACING_BACK -> "Posteriore"
                CameraCharacteristics.LENS_FACING_FRONT -> "Anteriore"
                else -> "Esterna"
            }
            val info = manager.getCameraCharacteristics(id)
            val ev = info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            JSONObject().put("id", id).put("name", "$name ($id)").put("zoom", maxZoom(info).toDouble())
                .put("evMin", ev?.lower ?: 0).put("evMax", ev?.upper ?: 0)
                .put("focus", nearest(info) > 0f)
        }
        return JSONArray(cameras).toString()
    }

    private fun maxZoom(info: CameraCharacteristics): Float = maxOf(
        1f,
        if (Build.VERSION.SDK_INT >= 30) info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper ?: 1f
        else info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
    )

    /** Distanza minima di messa a fuoco in diottrie; 0 se il fuoco è fisso. */
    private fun nearest(info: CameraCharacteristics) = info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

    /** Mette zoom, esposizione e fuoco scelti nella richiesta di scatto. */
    private fun tune(info: CameraCharacteristics, request: CaptureRequest.Builder) {
        val z = zoom.coerceIn(1f, maxZoom(info))
        if (Build.VERSION.SDK_INT >= 30) request.set(CaptureRequest.CONTROL_ZOOM_RATIO, z)
        else info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { area ->
            val w = (area.width() / z).toInt()
            val h = (area.height() / z).toInt()
            val x = (area.width() - w) / 2
            val y = (area.height() - h) / 2
            request.set(CaptureRequest.SCALER_CROP_REGION, Rect(x, y, x + w, y + h))
        }
        if (nearest(info) > 0f) {
            if (focus < 0f) request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            else {
                request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                request.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus.coerceIn(0f, 1f) * nearest(info))
            }
        }
        info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let {
            request.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposure.coerceIn(it.lower, it.upper))
        }
    }

    @Synchronized
    private fun adjust(newZoom: Float, newExposure: Int, newFocus: Float) {
        if (newZoom == zoom && newExposure == exposure && newFocus == focus) return
        focus = newFocus
        zoom = newZoom
        exposure = newExposure
        val request = builder ?: return
        val session = capture ?: return
        val id = current ?: return
        runCatching {
            tune(manager.getCameraCharacteristics(id), request)
            session.setRepeatingRequest(request.build(), null, handler)
        }
    }

    private fun frame(id: String): ByteArray? {
        asked = SystemClock.elapsedRealtime()
        synchronized(this) { if (current != id) open(id) }
        val end = SystemClock.elapsedRealtime() + 5000
        while (latest == null && current == id && SystemClock.elapsedRealtime() < end) Thread.sleep(20)
        // aspetta un fotogramma nuovo, per non mandare due volte lo stesso
        val fresh = SystemClock.elapsedRealtime() + 300
        while (latest === sent && current == id && SystemClock.elapsedRealtime() < fresh) Thread.sleep(5)
        return latest.also { sent = it }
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
                                set(CaptureRequest.JPEG_QUALITY, 60.toByte())
                                set(CaptureRequest.JPEG_ORIENTATION, info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0)
                                tune(info, this)
                            }
                            builder = request
                            camera.createCaptureSession(listOf(images.surface), object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    synchronized(this@Camera) {
                                        if (mine != session) return
                                        capture = s
                                        runCatching { s.setRepeatingRequest(request.build(), null, handler) }
                                    }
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
        capture = null
        builder = null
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
