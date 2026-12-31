package dev.yh192.usbcamera

import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/** CameraX analyzer that feeds frames into the hardware H.264 encoder. */
class FrameAnalyzer(
    private val onFormat: (width: Int, height: Int, fps: Int) -> Unit,
    private val onPacket: (payload: ByteArray, ptsUs: Long, rotation: Int, flags: Int) -> Unit,
    private val isStreaming: () -> Boolean,
    private val fps: Int = 30
) : ImageAnalysis.Analyzer {
    @Volatile private var encoder: H264Encoder? = null

    @Synchronized
    override fun analyze(image: ImageProxy) {
        try {
            if (!isStreaming()) {
                encoder?.close()
                encoder = null
                activeWidth = 0
                activeHeight = 0
                return
            }
            var active = encoder
            if (active == null || image.width != activeWidth || image.height != activeHeight) {
                active?.close()
                activeWidth = image.width
                activeHeight = image.height
                active = H264Encoder(image.width, image.height, fps, onFormat, onPacket)
                encoder = active
            }
            active.encode(image)
        } catch (error: Exception) {
            Log.e("YH192Camera", "H.264 frame processing failed", error)
        } finally {
            image.close()
        }
    }

    private var activeWidth = 0
    private var activeHeight = 0

    @Synchronized
    fun close() {
        encoder?.close()
        encoder = null
        activeWidth = 0
        activeHeight = 0
    }
}
