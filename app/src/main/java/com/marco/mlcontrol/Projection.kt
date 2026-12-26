package com.marco.mlcontrol

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Display
import android.view.WindowManager
import java.io.ByteArrayOutputStream

/** Mostra la conferma di Android per registrare lo schermo, poi avvia [ProjectionService]. */
class ProjectionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        val ask = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        runCatching { startActivityForResult(ask, 1) }.onFailure { finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && data != null) {
            runCatching {
                startForegroundService(
                    Intent(this, ProjectionService::class.java).putExtra("code", resultCode).putExtra("data", data)
                )
            }
        }
        finish()
    }
}

/**
 * Schermo fluido: registra lo schermo con MediaProjection finché Android lo permette.
 * Quando si ferma, lo schermo remoto torna alle schermate dell'Accessibilità.
 */
class ProjectionService : Service() {
    companion object {
        @Volatile var instance: ProjectionService? = null
        private const val WIDTH = 540
    }

    private val thread = HandlerThread("projection").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Object()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var picture: Bitmap? = null
    private var number = 0L
    private var sent = -1L
    private var jpeg: ByteArray? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val note = notification(this, "Schermo", "Schermo fluido attivo", "Lo schermo può essere visto da remoto")
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(7, note)
        if (projection != null) return START_NOT_STICKY
        runCatching {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val p = manager.getMediaProjection(intent.getIntExtra("code", 0), data)!!
            projection = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = stopSelf()
            }, handler)
            val size = size()
            val images = images(size)
            reader = images
            display = p.createVirtualDisplay(
                "mlcontrol", size.x, size.y, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, images.surface, null, handler
            )
            instance = this
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    /** Dimensione ridotta con le stesse proporzioni dello schermo, verticale o orizzontale. */
    @Suppress("DEPRECATION")
    private fun size(): Point {
        val real = Point()
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(real)
        val scale = WIDTH.toFloat() / minOf(real.x, real.y)
        return Point((real.x * scale).toInt(), (real.y * scale).toInt())
    }

    private fun images(size: Point): ImageReader {
        val images = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 2)
        images.setOnImageAvailableListener({ source ->
            runCatching {
                source.acquireLatestImage()?.use { image ->
                    val plane = image.planes[0]
                    val row = plane.rowStride / plane.pixelStride
                    synchronized(lock) {
                        var target = picture
                        if (target == null || target.width != row || target.height != image.height) {
                            target = Bitmap.createBitmap(row, image.height, Bitmap.Config.ARGB_8888)
                            picture = target
                        }
                        plane.buffer.rewind()
                        target.copyPixelsFromBuffer(plane.buffer)
                        number++
                        lock.notifyAll()
                    }
                }
            }
        }, handler)
        return images
    }

    /** Rotazione del telefono: si ridimensiona lo schermo virtuale. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val virtual = display ?: return
        val size = size()
        if (reader?.width == size.x && reader?.height == size.y) return
        val old = reader
        val images = images(size)
        reader = images
        virtual.resize(size.x, size.y, resources.displayMetrics.densityDpi)
        virtual.surface = images.surface
        old?.close()
    }

    /** L'ultimo fotogramma; se lo schermo è fermo aspetta un attimo per non rimandare sempre lo stesso. */
    fun frame(): ByteArray? = synchronized(lock) {
        if (number == sent) lock.wait(300)
        val source = picture ?: return null
        if (number != sent || jpeg == null) {
            val width = reader?.width?.coerceAtMost(source.width) ?: source.width
            val cut = if (width == source.width) source else Bitmap.createBitmap(source, 0, 0, width, source.height)
            val out = ByteArrayOutputStream()
            cut.compress(Bitmap.CompressFormat.JPEG, 50, out)
            jpeg = out.toByteArray()
            sent = number
        }
        jpeg
    }

    override fun onDestroy() {
        instance = null
        runCatching { display?.release() }
        runCatching { projection?.stop() }
        runCatching { reader?.close() }
        thread.quitSafely()
        super.onDestroy()
    }
}

/** Apre la conferma dal servizio di Accessibilità, che può farlo anche in secondo piano. */
fun askProjection(service: Context) = runCatching {
    service.startActivity(Intent(service, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess
