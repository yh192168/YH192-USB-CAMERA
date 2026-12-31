package dev.yh192.usbcamera

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var streamButton: Button
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var frameServer: FrameServer
    private var cameraProvider: ProcessCameraProvider? = null
    private var frameAnalyzer: FrameAnalyzer? = null
    private var useFrontCamera = false

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else setStatus("Camera permission is required.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cameraExecutor = Executors.newSingleThreadExecutor()
        frameServer = FrameServer { message -> runOnUiThread { setStatus(message) } }
        buildUi()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
        }

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        statusView = TextView(this).apply {
            text = "Starting camera…"
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 8, 4, 8)
        }
        root.addView(statusView)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val switchButton = Button(this).apply {
            text = "Switch camera"
            setOnClickListener {
                useFrontCamera = !useFrontCamera
                startCamera()
            }
        }
        streamButton = Button(this).apply {
            text = "Start USB stream"
            setOnClickListener {
                if (frameServer.isRunning) {
                    frameServer.stop()
                    frameAnalyzer?.close()
                    text = "Start USB stream"
                } else {
                    frameServer.start()
                    text = "Stop USB stream"
                }
            }
        }
        controls.addView(switchButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(streamButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(controls)
        setContentView(root)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                provider.unbindAll()
                frameAnalyzer?.close()
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                frameAnalyzer = FrameAnalyzer(
                    onFormat = { width, height, fps -> frameServer.setStreamFormat(width, height, fps) },
                    onPacket = { payload, ptsUs, rotation, flags ->
                        frameServer.publish(payload, ptsUs, rotation, flags)
                    },
                    isStreaming = { frameServer.isRunning },
                    onError = { message ->
                        runOnUiThread {
                            frameServer.stop()
                            frameAnalyzer?.close()
                            streamButton.text = "Start USB stream"
                            setStatus("Encoder stopped: " + message)
                        }
                    }
                )
                analysis.setAnalyzer(cameraExecutor, frameAnalyzer!!)

                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.bindToLifecycle(this, selector, preview, analysis)
                setStatus(if (useFrontCamera) "Front camera ready." else "Back camera ready.")
            } catch (error: Exception) {
                if (frameServer.isRunning) {
                    frameServer.stop()
                    frameAnalyzer?.close()
                    streamButton.text = "Start USB stream"
                }
                setStatus("Camera error: " + (error.message ?: error.javaClass.simpleName))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun setStatus(message: String) {
        if (::statusView.isInitialized) statusView.text = message
    }

    override fun onDestroy() {
        frameServer.stop()
        cameraProvider?.unbindAll()
        frameAnalyzer?.close()
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
