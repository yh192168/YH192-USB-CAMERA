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
    ) {
        val isCodecConfig: Boolean get() = flags and FLAG_CODEC_CONFIG != 0
        val isKeyFrame: Boolean get() = flags and FLAG_KEY_FRAME != 0
    }

    private val latestFrames = ArrayBlockingQueue<EncodedPacket>(MAX_QUEUED_FRAMES)
    @Volatile private var running = false
    @Volatile private var streamWidth = 0
    @Volatile private var streamHeight = 0
    @Volatile private var streamFps = 30
    @Volatile private var codecConfig: EncodedPacket? = null
    @Volatile private var waitingForSyncFrame = true
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    @Volatile private var worker: Thread? = null

    val isRunning: Boolean get() = running

    /** Called once for every new encoder, even when the dimensions are unchanged. */
    @Synchronized
    fun setStreamFormat(width: Int, height: Int, fps: Int) {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0)
        require(fps in 1..60)
        codecConfig = null
        latestFrames.clear()
        waitingForSyncFrame = true
        streamWidth = width
        streamHeight = height
        streamFps = fps
    }

    fun publish(payload: ByteArray, ptsUs: Long, rotation: Int, flags: Int) {
        if (payload.isEmpty() || !running) return
        val packet = EncodedPacket(payload, ptsUs, rotation, flags)

        if (packet.isCodecConfig) {
            // Always cache the latest encoder configuration for clients that
            // connect after the first output-format callback.
            val previous = codecConfig
            codecConfig = if (previous == null) {
                packet
            } else {
                EncodedPacket(previous.payload + payload, ptsUs, rotation, flags)
            }

            // A client may have connected before SPS/PPS became available. Keep
            // CSD in the live queue even while waiting for the first IDR frame.
            if (!latestFrames.offer(packet)) {
                latestFrames.clear()
                waitingForSyncFrame = true
                latestFrames.offer(packet)
            }
            if (!packet.isKeyFrame) return
        }

        if (waitingForSyncFrame) {
            if (!packet.isKeyFrame) return

            // Preserve any just-arrived SPS/PPS packets; only discard dependent
            // non-key frames. The decoder must see CSD before the first IDR.
            val pendingConfig = latestFrames.toList().filter { it.isCodecConfig }
            latestFrames.clear()
            pendingConfig.forEach { latestFrames.offer(it) }
            latestFrames.offer(packet)
            waitingForSyncFrame = false
            return
        }

        if (!latestFrames.offer(packet)) {
            // Never forward a broken prediction chain after dropping a P-frame.
            latestFrames.clear()
            waitingForSyncFrame = true
            if (packet.isKeyFrame) {
                codecConfig?.let { latestFrames.offer(it) }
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
        val thread = Thread({ serve() }, "YH192-TCP-Server").apply {
            isDaemon = true
        }
        worker = thread
        thread.start()
        onStatus("USB stream server starting on 127.0.0.1:" + PORT)
    }

    @Synchronized
    fun stop() {
        val stoppingWorker = worker
        running = false
        latestFrames.clear()
        waitingForSyncFrame = true
        codecConfig = null
        streamWidth = 0
        streamHeight = 0
        try { clientSocket?.close() } catch (_: IOException) {}
        try { serverSocket?.close() } catch (_: IOException) {}
        stoppingWorker?.interrupt()

        if (stoppingWorker != null && stoppingWorker !== Thread.currentThread()) {
            try {
                stoppingWorker.join(400)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        if (worker === stoppingWorker) worker = null
        onStatus("USB stream stopped.")
    }

    private fun isActiveSession(thread: Thread): Boolean =
        running && worker === thread

    private fun serve() {
        val thisWorker = Thread.currentThread()
        var localServer: ServerSocket? = null
        try {
            val server = ServerSocket()
            localServer = server
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))

            // stop() may have been called while bind() was in progress.
            if (!isActiveSession(thisWorker)) {
                server.close()
                return
            }
            serverSocket = server
            onStatus("Waiting for Windows. Run: adb forward tcp:" + PORT + " tcp:" + PORT)

            while (isActiveSession(thisWorker)) {
                val client = server.accept()
                clientSocket = client
                client.tcpNoDelay = true
                latestFrames.clear()
                waitingForSyncFrame = true
                try {
                    sendFrames(client, thisWorker)
                } catch (error: IOException) {
                    if (isActiveSession(thisWorker)) {
                        Log.i("YH192Camera", "Receiver disconnected", error)
                    }
                } finally {
                    try { client.close() } catch (_: IOException) {}
                    if (clientSocket === client) clientSocket = null
                    latestFrames.clear()
                    waitingForSyncFrame = true
                    if (isActiveSession(thisWorker)) {
                        onStatus("PC disconnected. Waiting for Windows.")
                    }
                }
            }
        } catch (error: IOException) {
            if (isActiveSession(thisWorker)) {
                onStatus("USB server error: " + error.message)
            }
        } finally {
            try { localServer?.close() } catch (_: IOException) {}
            if (serverSocket === localServer) serverSocket = null
            if (worker === thisWorker) {
                running = false
                try { clientSocket?.close() } catch (_: IOException) {}
                clientSocket = null
                worker = null
            }
        }
    }

    @Throws(IOException::class)
    private fun sendFrames(client: Socket, session: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (isActiveSession(session) && (streamWidth == 0 || streamHeight == 0)) {
            if (System.nanoTime() >= deadline) {
                throw IOException("Camera format was not initialized")
            }
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                if (!isActiveSession(session)) return
                Thread.currentThread().interrupt()
            }
        }
        if (!isActiveSession(session)) return

        val width = streamWidth
        val height = streamHeight
        val fps = streamFps
        val output = BufferedOutputStream(client.getOutputStream(), 128 * 1024)
        output.write(MAGIC)
        output.write(ByteBuffer.allocate(9).order(ByteOrder.BIG_ENDIAN)
            .putShort(VERSION.toShort())
            .put(CODEC_H264.toByte())
            .putShort(width.toShort())
            .putShort(height.toShort())
            .putShort(fps.toShort())
            .array())
        codecConfig?.let { writePacket(output, it) }
        output.flush()
        onStatus("Windows connected. Streaming H.264.")

        while (isActiveSession(session) && !client.isClosed) {
            val packet = try {
                latestFrames.poll(500, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                if (!isActiveSession(session)) return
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
