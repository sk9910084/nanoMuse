package io.github.nanomuse.perception

import android.graphics.Bitmap

/**
 * One captured screen frame.
 *
 * The bitmap is owned by the caller: [LiveScreenCapture.latestFrame] returns a
 * copy, so the caller must recycle it when done. The bitmap handed to the
 * [LiveScreenCapture.onFrame] listener is borrowed for the duration of that
 * call only: do not recycle it and do not keep it after returning.
 */
data class ScreenFrame(
    val bitmap: Bitmap,
    val timestampMs: Long,
) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
}
