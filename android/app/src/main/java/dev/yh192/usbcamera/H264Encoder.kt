package dev.yh192.usbcamera

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/**
 * H.264 encoder using the platform MediaCodec API and flexible YUV input images.
 * The caller must invoke encode() from one serialized camera-analysis thread.
 */
class H264Encoder(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val onFormat: (width: Int, height: Int, fps: Int) -> Unit,
    private val onPacket: (payload: ByteArray, ptsUs: Long, rotation: Int, flags: Int) -> Unit
) : AutoCloseable {
    companion object {
        const val FLAG_KEY_FRAME = 0x0001
        const val FLAG_CODEC_CONFIG = 0x0002
        private const val TAG = "YH192Camera"
        private const val MIME = "video/avc"
    }

    private val codec: MediaCodec
    private val bufferInfo = MediaCodec.BufferInfo()
    private var lastPtsUs = 0L
    private var closed = false

    init {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "H.264 requires positive even dimensions"
        }
        require(fps in 1..60) { "fps must be in 1..60" }

        codec = createEncoder()
        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, width * height * 4)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, width * height * 3 / 2)
            // Request minimal encoder buffering; unsupported hints are ignored by codecs.
            setInteger(MediaFormat.KEY_LATENCY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val selectedInfo = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { it.name == codec.name }
        val acceleration = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when {
                selectedInfo?.isHardwareAccelerated == true -> "hardware accelerated"
                selectedInfo?.isSoftwareOnly == true -> "software"
                else -> "acceleration unknown"
            }
        } else {
            "acceleration classification unavailable before Android 10"
        }
        Log.i(TAG, "Using H.264 encoder: " + codec.name + " (" + acceleration +
            ", " + width + "x" + height + " @ " + fps + "fps, " +
            (width * height * 4) + " bit/s target)")
        onFormat(width, height, fps)
    }

    private fun createEncoder(): MediaCodec {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) } &&
                    try {
                        info.getCapabilitiesForType(MIME).colorFormats.contains(
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                        )
                    } catch (_: Exception) {
                        false
                    }
            }
            .sortedByDescending { info ->
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isHardwareAccelerated
            }
        val selected = infos.firstOrNull()
        return if (selected != null) MediaCodec.createByCodecName(selected.name)
        else MediaCodec.createEncoderByType(MIME)
    }

    fun encode(image: ImageProxy) {
        check(!closed) { "encoder is closed" }
        require(image.width == width && image.height == height) {
            "CameraX produced " + image.width + "x" + image.height +
                "; encoder expects " + width + "x" + height
        }

        val inputIndex = codec.dequeueInputBuffer(0)
        if (inputIndex >= 0) {
            val inputImage = codec.getInputImage(inputIndex)
            if (inputImage != null) {
                try {
                    copyYuvImage(image, inputImage)
                    val sourcePtsUs = image.imageInfo.timestamp / 1000L
                    val ptsUs = maxOf(sourcePtsUs, lastPtsUs + 1L)
                    lastPtsUs = ptsUs
                    codec.queueInputBuffer(inputIndex, 0, width * height * 3 / 2, ptsUs, 0)
                } catch (error: Exception) {
                    codec.queueInputBuffer(inputIndex, 0, 0, lastPtsUs + 1L, 0)
                    throw error
                }
            } else {
                codec.queueInputBuffer(inputIndex, 0, 0, lastPtsUs + 1L, 0)
                throw IllegalStateException("MediaCodec did not provide a writable input image")
            }
        }
        drain(image.imageInfo.rotationDegrees)
    }

    private fun copyYuvImage(source: ImageProxy, destination: Image) {
        val sourcePlanes = source.planes
        val destinationPlanes = destination.planes
        check(sourcePlanes.size == 3 && destinationPlanes.size == 3) { "Expected three YUV planes" }
        for (planeIndex in 0..2) {
            val sourcePlane = sourcePlanes[planeIndex]
            val destinationPlane = destinationPlanes[planeIndex]
            val columns = if (planeIndex == 0) width else width / 2
            val rows = if (planeIndex == 0) height else height / 2
            copyPlane(
                sourcePlane.buffer, sourcePlane.rowStride, sourcePlane.pixelStride,
                destinationPlane.buffer, destinationPlane.rowStride, destinationPlane.pixelStride,
                columns, rows
            )
        }
    }

    private fun copyPlane(
        source: ByteBuffer,
        sourceRowStride: Int,
        sourcePixelStride: Int,
        destination: ByteBuffer,
        destinationRowStride: Int,
        destinationPixelStride: Int,
        columns: Int,
        rows: Int
    ) {
        val src = source.duplicate()
        val dst = destination.duplicate()
        val srcBase = src.position()
        val dstBase = dst.position()
        for (row in 0 until rows) {
            val srcRow = srcBase + row * sourceRowStride
            val dstRow = dstBase + row * destinationRowStride
            for (column in 0 until columns) {
                val srcIndex = srcRow + column * sourcePixelStride
                val dstIndex = dstRow + column * destinationPixelStride
                require(srcIndex < src.limit() && dstIndex < dst.limit()) {
                    "YUV plane stride exceeds the provided buffer"
                }
                dst.put(dstIndex, src.get(srcIndex))
            }
        }
    }

    private fun drain(rotationDegrees: Int) {
        while (true) {
            when (val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> emitCodecSpecificData(codec.outputFormat, rotationDegrees)
                MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                else -> {
                    if (outputIndex < 0) continue
                    try {
                        val output = codec.getOutputBuffer(outputIndex)
                        if (output != null && bufferInfo.size > 0) {
                            val bytes = ByteArray(bufferInfo.size)
                            val view = output.duplicate()
                            view.position(bufferInfo.offset)
                            view.limit(bufferInfo.offset + bufferInfo.size)
                            view.get(bytes)
                            val flags = buildSet {
                                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) add(FLAG_KEY_FRAME)
                                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) add(FLAG_CODEC_CONFIG)
                            }.fold(0) { result, flag -> result or flag }
                            onPacket(toAnnexB(bytes), bufferInfo.presentationTimeUs,
                                rotationDegrees, flags)
                        }
                    } finally {
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
        }
    }

    private fun emitCodecSpecificData(format: MediaFormat, rotationDegrees: Int) {
        val parts = listOf("csd-0", "csd-1").mapNotNull { key ->
            if (format.containsKey(key)) format.getByteBuffer(key)?.let { buffer ->
                val copy = buffer.duplicate()
                ByteArray(copy.remaining()).also { copy.get(it) }
            } else null
        }
        if (parts.isNotEmpty()) {
            onPacket(parts.fold(ByteArray(0)) { acc, bytes -> acc + toAnnexB(bytes) },
                0L, rotationDegrees, FLAG_CODEC_CONFIG)
        }
    }

    /** Convert 4-byte length-prefixed AVC NAL units to Annex-B start-code form. */
    private fun toAnnexB(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val startCode4 = data.size >= 5 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
            data[2] == 0.toByte() && data[3] == 1.toByte() && data[4] != 0.toByte()
        val startCode3 = data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
            data[2] == 1.toByte() && data[3] != 0.toByte()
        if (startCode4 || startCode3) return data
        val output = java.io.ByteArrayOutputStream(data.size + 16)
        var offset = 0
        while (offset + 4 <= data.size) {
            val length = ((data[offset].toInt() and 0xff) shl 24) or
                ((data[offset + 1].toInt() and 0xff) shl 16) or
                ((data[offset + 2].toInt() and 0xff) shl 8) or
                (data[offset + 3].toInt() and 0xff)
            if (length <= 0 || offset + 4 + length > data.size) {
                output.reset()
                output.write(byteArrayOf(0, 0, 0, 1))
                output.write(data)
                return output.toByteArray()
            }
            output.write(byteArrayOf(0, 0, 0, 1))
            output.write(data, offset + 4, length)
            offset += 4 + length
        }
        if (offset != data.size || output.size() == 0) {
            return byteArrayOf(0, 0, 0, 1) + data
        }
        return output.toByteArray()
    }

    override fun close() {
        if (closed) return
        closed = true
        try { codec.stop() } catch (_: Exception) {}
        try { codec.release() } catch (_: Exception) {}
    }
}
