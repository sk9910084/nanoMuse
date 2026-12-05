package io.github.nanomuse.perception

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.openminis.app.R
import java.nio.ByteBuffer

/**
 * Foreground service that captures the phone screen continuously through
 * MediaProjection and hands frames to [LiveScreenCapture].
 *
 * The service is started by [LiveScreenCapture.onPermissionResult] with the
 * result of the system screen-capture consent dialog. It promotes itself to a
 * foreground service of type mediaProjection before calling
 * MediaProjectionManager.getMediaProjection, which Android requires from API
 * 29 onward. Capture ends when [LiveScreenCapture.stop] is called, when the
 * user taps Stop on the notification, or when the user revokes capture from
 * the system (the MediaProjection callback then stops the service).
 *
 * The service never restarts itself: if the process dies, the capture
 * permission dies with it, so START_NOT_STICKY is correct.
 *
 * Manifest wiring (not part of this file): the service must be declared with
 * android:foregroundServiceType="mediaProjection", and the
 * FOREGROUND_SERVICE_MEDIA_PROJECTION permission must be declared.
 */
class LiveScreenService : Service() {

    companion object {
        const val ACTION_START = "io.github.nanomuse.perception.ACTION_START"
        const val ACTION_STOP = "io.github.nanomuse.perception.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val TAG = "LiveScreenService"
        private const val CHANNEL_ID = "live_screen"
        private const val NOTIFICATION_ID = 9003
        private const val VIRTUAL_DISPLAY_NAME = "nanoMuseLiveScreen"
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var lastFrameMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopForegroundAndRemove()
            stopSelf()
            return START_NOT_STICKY
        }
        if (mediaProjection != null) {
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || resultData == null) {
            Log.w(TAG, "start without a capture permission result")
            LiveScreenCapture.onServiceError("Screen capture permission was not granted")
            stopSelf()
            return START_NOT_STICKY
        }
        // Android 10 and later refuse getMediaProjection unless a foreground
        // service of type mediaProjection is already running.
        promoteToForeground()
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (t: SecurityException) {
            Log.w(TAG, "getMediaProjection refused: ${t.message}")
            LiveScreenCapture.onServiceError("Screen capture was refused by the system")
            stopForegroundAndRemove()
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection == null) {
            Log.w(TAG, "getMediaProjection returned null")
            LiveScreenCapture.onServiceError("Screen capture could not start")
            stopForegroundAndRemove()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startCapture(projection)) {
            projection.stop()
            LiveScreenCapture.onServiceError("Screen capture could not start")
            stopForegroundAndRemove()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundAndRemove() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun startCapture(projection: MediaProjection): Boolean {
        val metrics = resources.displayMetrics
        val longestEdge = maxOf(metrics.widthPixels, metrics.heightPixels)
        val scale = minOf(1f, LiveScreenCapture.MAX_CAPTURE_EDGE_PX.toFloat() / longestEdge.toFloat())
        val width = (metrics.widthPixels * scale).toInt().coerceAtLeast(1)
        val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)

        val thread = HandlerThread("LiveScreenCapture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, handler)

        val display = projection.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler,
        )
        if (display == null) {
            Log.w(TAG, "createVirtualDisplay returned null")
            reader.close()
            imageReader = null
            thread.quitSafely()
            captureThread = null
            captureHandler = null
            return false
        }
        virtualDisplay = display
        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                // The user revoked capture from the system.
                Log.i(TAG, "MediaProjection stopped by the system")
                LiveScreenCapture.onServiceError("Screen capture was stopped")
                stopCapture()
                stopForegroundAndRemove()
                stopSelf()
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, handler)
        LiveScreenCapture.onServiceStarted(width, height)
        Log.i(TAG, "live screen capture running at ${width}x$height")
        return true
    }

    private fun onImageAvailable(reader: ImageReader) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrameMs < LiveScreenCapture.MIN_FRAME_INTERVAL_MS) {
            return
        }
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            Log.w(TAG, "acquireLatestImage failed: ${t.message}")
            null
        } ?: return
        try {
            val bitmap = imageToBitmap(image) ?: return
            lastFrameMs = now
            LiveScreenCapture.onFrameCaptured(bitmap, System.currentTimeMillis())
        } finally {
            image.close()
        }
    }

    /**
     * Converts one captured image to a bitmap. The image buffer rows can be
     * wider than the image (row stride padding), so the bitmap is built at
     * the padded width and cropped to the real width when they differ.
     */
    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        if (pixelStride <= 0 || rowStride < pixelStride * width) {
            return null
        }
        val paddedWidth = width + (rowStride - pixelStride * width) / pixelStride
        return try {
            val full = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buffer)
            if (paddedWidth == width) {
                full
            } else {
                val cropped = Bitmap.createBitmap(full, 0, 0, width, height)
                full.recycle()
                cropped
            }
        } catch (t: Throwable) {
            Log.w(TAG, "frame conversion failed: ${t.message}")
            null
        }
    }

    private fun stopCapture() {
        try {
            imageReader?.setOnImageAvailableListener(null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "clearing image listener failed: ${t.message}")
        }
        try {
            virtualDisplay?.release()
        } catch (t: Throwable) {
            Log.w(TAG, "releasing virtual display failed: ${t.message}")
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "closing image reader failed: ${t.message}")
        }
        imageReader = null
        try {
            val callback = projectionCallback
            if (callback != null) {
                mediaProjection?.unregisterCallback(callback)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "unregistering projection callback failed: ${t.message}")
        }
        projectionCallback = null
        try {
            mediaProjection?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stopping projection failed: ${t.message}")
        }
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        LiveScreenCapture.onServiceStopped()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) {
            return
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.nm_live_screen_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, LiveScreenService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.nm_live_screen_title))
            .setContentText(getString(R.string.nm_live_screen_text))
            .setSmallIcon(R.drawable.ic_stat_nanomuse)
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.nm_live_screen_stop), stop)
            .build()
    }
}
