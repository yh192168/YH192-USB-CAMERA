package dev.yh192.usbcamera

import android.util.Log
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Loopback H.264 TCP server. ADB forwards the host port to this device port. */
class FrameServer(private val onStatus: (String) -> Unit) {
    companion object {
        const val PORT = 8765
        private val MAGIC = "YH192CAM".toByteArray(Charsets.US_ASCII)
        private const val VERSION = 2
        private const val CODEC_H264 = 1
        private const val FLAG_KEY_FRAME = H264Encoder.FLAG_KEY_FRAME
        private const val FLAG_CODEC_CONFIG = H264Encoder.FLAG_CODEC_CONFIG
        private const val MAX_QUEUED_FRAMES = 3
    }

    private data class EncodedPacket(
        val payload: ByteArray,
        val ptsUs: Long,
        val rotation: Int,
        val flags: Int
    )

    private val latestFrames = ArrayBlockingQueue<EncodedPacket>(MAX_QUEUED_FRAMES)
    @Volatile private var running = false
    @Volatile private var streamWidth = 0
    @Volatile private var streamHeight = 0
    @Volatile private var streamFps = 30
    @Volatile private var codecConfig: EncodedPacket? = null
    @Volatile private var waitingForSyncFrame = true
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    private var worker: Thread? = null

    val isRunning: Boolean get() = running

    @Synchronized
    fun setStreamFormat(width: Int, height: Int, fps: Int) {
        if (streamWidth != width || streamHeight != height || streamFps != fps) {
            codecConfig = null
            latestFrames.clear()
        }
        streamWidth = width
        streamHeight = height
        streamFps = fps
    }

    fun publish(payload: ByteArray, ptsUs: Long, rotation: Int, flags: Int) {
        if (payload.isEmpty()) return
        val packet = EncodedPacket(payload, ptsUs, rotation, flags)
        if (flags and FLAG_CODEC_CONFIG != 0) {
            val previous = codecConfig
            codecConfig = if (previous == null) packet else EncodedPacket(
                previous.payload + payload, ptsUs, rotation, flags
            )
            // If a client is already connected, forward updated SPS/PPS now.
            if (running && !latestFrames.offer(packet)) {
                latestFrames.clear()
                waitingForSyncFrame = true
            }
            if (flags and FLAG_KEY_FRAME == 0) return
        }
        if (!running) return
        if (waitingForSyncFrame) {
            if (flags and FLAG_KEY_FRAME == 0) return
            latestFrames.clear()
            latestFrames.offer(packet)
            waitingForSyncFrame = false
            return
        }
        if (!latestFrames.offer(packet)) {
            // Never forward a broken prediction chain after dropping a P-frame.
            latestFrames.clear()
            waitingForSyncFrame = true
            if (flags and FLAG_KEY_FRAME != 0) {
                latestFrames.offer(packet)
                waitingForSyncFrame = false
            }
        }
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        waitingForSyncFrame = true
        latestFrames.clear()
        worker = Thread({ serve() }, "YH192-TCP-Server").apply {
            isDaemon = true
            start()
        }
        onStatus("USB stream server starting on 127.0.0.1:" + PORT)
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        latestFrames.clear()
        waitingForSyncFrame = true
        // Keep the last encoder format and SPS/PPS. A quick stop/start can reuse
        // the active encoder; clearing these fields would leave the listener
        // waiting forever for a format callback that will not happen again.
        try { clientSocket?.close() } catch (_: IOException) {}
        try { serverSocket?.close() } catch (_: IOException) {}
        worker?.interrupt()
        onStatus("USB stream stopped.")
    }

    private fun serve() {
        try {
            val server = ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
            serverSocket = server
            onStatus("Waiting for Windows. Run: adb forward tcp:" + PORT + " tcp:" + PORT)

            while (running) {
                val client = server.accept()
                clientSocket = client
                client.tcpNoDelay = true
                latestFrames.clear()
                waitingForSyncFrame = true
                try {
                    sendFrames(client)
                } catch (error: IOException) {
                    if (running) Log.i("YH192Camera", "Receiver disconnected", error)
                } finally {
                    try { client.close() } catch (_: IOException) {}
                    clientSocket = null
                    latestFrames.clear()
                    waitingForSyncFrame = true
                    if (running) onStatus("PC disconnected. Waiting for Windows.")
                }
            }
        } catch (error: IOException) {
            if (running) onStatus("USB server error: " + error.message)
        } finally {
            running = false
            try { clientSocket?.close() } catch (_: IOException) {}
            try { serverSocket?.close() } catch (_: IOException) {}
            clientSocket = null
            serverSocket = null
        }
    }

    @Throws(IOException::class)
    private fun sendFrames(client: Socket) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (running && (streamWidth == 0 || streamHeight == 0)) {
            if (System.nanoTime() >= deadline) throw IOException("Camera format was not initialized")
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                if (!running) return
                Thread.currentThread().interrupt()
            }
        }
        if (!running) return

        val output = BufferedOutputStream(client.getOutputStream(), 128 * 1024)
        output.write(MAGIC)
        output.write(ByteBuffer.allocate(9).order(ByteOrder.BIG_ENDIAN)
            .putShort(VERSION.toShort())
            .put(CODEC_H264.toByte())
            .putShort(streamWidth.toShort())
            .putShort(streamHeight.toShort())
            .putShort(streamFps.toShort())
            .array())
        codecConfig?.let { writePacket(output, it) }
        output.flush()
        onStatus("Windows connected. Streaming H.264.")

        while (running && !client.isClosed) {
            val packet = try {
                latestFrames.poll(500, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                if (!running) return
                continue
            } ?: continue
            writePacket(output, packet)
            output.flush()
        }
    }

    @Throws(IOException::class)
    private fun writePacket(output: BufferedOutputStream, packet: EncodedPacket) {
        val header = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putInt(packet.payload.size)
            .putLong(packet.ptsUs)
            .putShort(packet.rotation.toShort())
            .putShort(packet.flags.toShort())
            .array()
        output.write(header)
        output.write(packet.payload)
    }
}
