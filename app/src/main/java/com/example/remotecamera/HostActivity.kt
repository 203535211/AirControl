package com.example.remotecamera

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 被控端：打开本机摄像头，用 CameraX 采集，
 * ImageAnalysis 每帧转 JPEG 放到 CameraHub.latestJpeg，
 * StreamServer 通过 HTTP 对外推流。
 */
class HostActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var tvStatus: TextView
    private lateinit var tvAddress: TextView
    private lateinit var btnStartStop: Button

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var streaming = false
    private var lastFrameTime = 0L

    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_host)

        previewView = findViewById(R.id.previewView)
        tvStatus = findViewById(R.id.tvStatus)
        tvAddress = findViewById(R.id.tvAddress)
        btnStartStop = findViewById(R.id.btnStartStop)

        cameraExecutor = Executors.newSingleThreadExecutor()

        // StreamServer 的指令回调：都在 HTTP 线程调用，切回主线程操作相机
        CameraHub.onSwitchCamera = { runOnUiThread { switchCamera() } }
        CameraHub.onFlash = { on -> runOnUiThread { setFlash(on) } }
        CameraHub.onZoom = { ratio -> runOnUiThread { setZoom(ratio) } }
        CameraHub.onTakePhoto = { callback ->
            val capture = imageCapture
            if (capture == null) {
                callback(CameraHub.latestJpeg)
            } else {
                capture.takePicture(
                    cameraExecutor,
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val jpeg = YuvUtils.imageToJpeg(image, 85)
                            image.close()
                            callback(jpeg ?: CameraHub.latestJpeg)
                        }

                        override fun onError(exception: ImageCaptureException) {
                            callback(CameraHub.latestJpeg)
                        }
                    }
                )
            }
        }

        btnStartStop.setOnClickListener {
            if (streaming) stopStreaming() else startStreaming()
        }
        findViewById<Button>(R.id.btnSwitchCamera).setOnClickListener { switchCamera() }

        startCamera()
        updateAddress()
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { image ->
                    try {
                        val now = System.currentTimeMillis()
                        // 限流到约 10fps，省电也省带宽
                        if (now - lastFrameTime >= 100) {
                            lastFrameTime = now
                            YuvUtils.imageToJpeg(image, 70)?.let { CameraHub.setFrame(it) }
                        }
                    } finally {
                        image.close()
                    }
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()

                val selector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()
                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    this, selector, preview, analysis, imageCapture
                )
                CameraHub.lensFacing = lensFacing
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "打开相机失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        CameraHub.lensFacing = lensFacing
        CameraHub.flashOn = false
        startCamera()
    }

    private fun setFlash(on: Boolean) {
        try {
            camera?.cameraControl?.enableTorch(on)
            CameraHub.flashOn = on
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun setZoom(ratio: Float) {
        try {
            camera?.cameraControl?.setLinearZoom(ratio.coerceIn(0f, 1f))
            CameraHub.zoomRatio = ratio.coerceIn(0f, 1f)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startStreaming() {
        val intent = Intent(this, CameraStreamService::class.java).apply {
            action = CameraStreamService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        streaming = true
        btnStartStop.text = "停止推流"
        tvStatus.text = "推流中：正在被远程查看相机"
        updateAddress()
        Toast.makeText(this, "已开始推流，通知栏有常驻提示", Toast.LENGTH_SHORT).show()
    }

    private fun stopStreaming() {
        val intent = Intent(this, CameraStreamService::class.java).apply {
            action = CameraStreamService.ACTION_STOP
        }
        startService(intent)
        streaming = false
        btnStartStop.text = "开始推流"
        tvStatus.text = "未推流"
    }

    private fun updateAddress() {
        val ip = IpUtils.getLanIp()
        tvAddress.text = if (ip != null) {
            "本机地址：$ip:8080\n浏览器可打开 http://$ip:8080/"
        } else {
            "本机地址：获取失败，请确认已连 WiFi（不要用流量）"
        }
    }

    override fun onDestroy() {
        if (streaming) stopStreaming()
        CameraHub.onSwitchCamera = null
        CameraHub.onFlash = null
        CameraHub.onZoom = null
        CameraHub.onTakePhoto = null
        try { cameraExecutor.shutdown() } catch (_: Exception) { }
        super.onDestroy()
    }
}
