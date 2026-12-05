package io.github.nanomuse.perception

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/**
 * Live screen capture via MediaProjection: the agent watches the phone screen
 * continuously, like a human, instead of taking repeated screenshots.
 *
 * Flow, in order:
 * 1. The agent calls [createScreenCaptureIntent] and launches the returned
 *    intent from an Activity (Activity Result API). Android shows the system
 *    screen-capture consent dialog; the user grants it once per capture.
 * 2. The Activity forwards the result to [onPermissionResult], which starts
 *    [LiveScreenService]. The service promotes itself to a foreground service
 *    of type mediaProjection, then creates the VirtualDisplay.
 * 3. Frames arrive through [onFrame] and [latestFrame] until [stop] is called
 *    or the user revokes capture from the system.
 *
 * The service owns the capture. This object only owns the agent-facing API:
 * state, the newest frame, and the start and stop calls. Hands is untouched:
 * this is a separate, direct way to see the screen.
 */
object LiveScreenCapture {

    enum class State {
        IDLE,
        AWAITING_PERMISSION,
        RUNNING,
        STOPPED,
        ERROR,
    }

    private const val TAG = "LiveScreenCapture"

    /** Longest captured edge, in pixels. Bounds memory: one RGBA frame at this size is about 8 MB. */
    const val MAX_CAPTURE_EDGE_PX = 1080

    /** Minimum gap between delivered frames, in milliseconds. The display refreshes far faster than the agent can use. */
    const val MIN_FRAME_INTERVAL_MS = 250L

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _frameCount = MutableStateFlow(0L)
    val frameCount: StateFlow<Long> = _frameCount.asStateFlow()

    private val _lastFrameAtMs = MutableStateFlow(0L)
    val lastFrameAtMs: StateFlow<Long> = _lastFrameAtMs.asStateFlow()

    private val _captureWidthPx = MutableStateFlow(0)
    val captureWidthPx: StateFlow<Int> = _captureWidthPx.asStateFlow()

    private val _captureHeightPx = MutableStateFlow(0)
    val captureHeightPx: StateFlow<Int> = _captureHeightPx.asStateFlow()

    // nanoMuse: the agent (live_screen tool) asks the Activity to launch the
    // system consent intent. MainActivity collects this and launches it.
    private val _startRequested = MutableStateFlow(false)
    val startRequested: StateFlow<Boolean> = _startRequested.asStateFlow()

    /** nanoMuse: ask the Activity to launch the screen-capture consent intent. */
    fun requestStart() {
        _startRequested.value = true
    }

    /** nanoMuse: clear a start request (called once the intent is launched). */
    fun clearStartRequest() {
        _startRequested.value = false
    }

    /**
     * Called on each delivered frame, already throttled to [MIN_FRAME_INTERVAL_MS].
     * Runs on the capture thread, so keep it short and never block. The frame
     * bitmap is borrowed for the duration of the call: do not recycle it and do
     * not keep it after returning. Call [latestFrame] for an owned copy.
     */
    @Volatile
    var onFrame: ((ScreenFrame) -> Unit)? = null

    private val frameLock = Any()
    private var latestBitmap: Bitmap? = null
    private var latestTimestampMs: Long = 0L

    fun isRunning(): Boolean = state.value == State.RUNNING

    /**
     * Builds the system screen-capture consent intent. Launch it from an
     * Activity and forward the result to [onPermissionResult].
     */
    fun createScreenCaptureIntent(context: Context): Intent {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        _state.value = State.AWAITING_PERMISSION
        _lastError.value = null
        return manager.createScreenCaptureIntent()
    }

    /**
     * Call from the Activity result callback with the consent result.
     * Returns true when live capture was started.
     */
    fun onPermissionResult(context: Context, resultCode: Int, data: Intent?): Boolean {
        if (resultCode != Activity.RESULT_OK || data == null) {
            _state.value = State.IDLE
            _lastError.value = "Screen capture permission was not granted"
            return false
        }
        val intent = Intent(context, LiveScreenService::class.java).apply {
            action = LiveScreenService.ACTION_START
            putExtra(LiveScreenService.EXTRA_RESULT_CODE, resultCode)
            putExtra(LiveScreenService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(context, intent)
        return true
    }

    /** Stops live capture. Safe to call when capture is not running. */
    fun stop(context: Context) {
        context.stopService(Intent(context, LiveScreenService::class.java))
    }

    /**
     * Newest frame, as a caller-owned copy, or null when no frame has arrived
     * yet. The caller must recycle the returned bitmap when done.
     */
    fun latestFrame(): ScreenFrame? {
        synchronized(frameLock) {
            val bitmap = latestBitmap ?: return null
            return ScreenFrame(bitmap.copy(Bitmap.Config.ARGB_8888, false), latestTimestampMs)
        }
    }

    /** Newest frame encoded as JPEG, or null when no frame has arrived yet. */
    fun latestFrameJpeg(quality: Int = 80): ByteArray? {
        val frame = latestFrame() ?: return null
        return try {
            ByteArrayOutputStream().use { out ->
                frame.bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
                out.toByteArray()
            }
        } finally {
            frame.bitmap.recycle()
        }
    }

    /** Called by [LiveScreenService] for each captured frame. Not part of the agent API. */
    internal fun onFrameCaptured(bitmap: Bitmap, timestampMs: Long) {
        synchronized(frameLock) {
            latestBitmap?.recycle()
            latestBitmap = bitmap
            latestTimestampMs = timestampMs
        }
        _frameCount.value += 1
        _lastFrameAtMs.value = timestampMs
        try {
            onFrame?.invoke(ScreenFrame(bitmap, timestampMs))
        } catch (t: Throwable) {
            Log.w(TAG, "onFrame listener failed: ${t.message}")
        }
    }

    /** Called by [LiveScreenService] once the VirtualDisplay is live. Not part of the agent API. */
    internal fun onServiceStarted(widthPx: Int, heightPx: Int) {
        _captureWidthPx.value = widthPx
        _captureHeightPx.value = heightPx
        _lastError.value = null
        _state.value = State.RUNNING
    }

    /** Called by [LiveScreenService] when capture stops cleanly. Not part of the agent API. */
    internal fun onServiceStopped() {
        clearLatestFrame()
        _captureWidthPx.value = 0
        _captureHeightPx.value = 0
        _state.value = State.STOPPED
    }

    /** Called by [LiveScreenService] when capture fails or is revoked. Not part of the agent API. */
    internal fun onServiceError(message: String) {
        clearLatestFrame()
        _captureWidthPx.value = 0
        _captureHeightPx.value = 0
        _lastError.value = message
        _state.value = State.ERROR
    }

    private fun clearLatestFrame() {
        synchronized(frameLock) {
            latestBitmap?.recycle()
            latestBitmap = null
            latestTimestampMs = 0L
        }
    }
}
