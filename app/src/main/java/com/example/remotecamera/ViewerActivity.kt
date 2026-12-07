package com.example.remotecamera

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 控制端：输入被控端 IP:端口，循环拉 /snapshot.jpg 显示，
 * 按钮通过 HTTP GET 发指令到被控端，拍照通过 /take_photo
 * 拿 JPEG 并保存到本机相册。
 */
class ViewerActivity : AppCompatActivity() {

    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var tvStatus: TextView
    private lateinit var ivStream: ImageView
    private lateinit var btnConnect: Button
    private lateinit var btnFlash: Button
    private lateinit var tvZoom: TextView

    @Volatile
    private var streaming = false
    private var streamThread: Thread? = null
    private var flashOn = false

    private fun baseUrl(): String? {
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().ifEmpty { "8080" }
        if (ip.isEmpty()) return null
        return "http://$ip:$port"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        etIp = findViewById(R.id.etIp)
        etPort = findViewById(R.id.etPort)
        tvStatus = findViewById(R.id.tvStatus)
        ivStream = findViewById(R.id.ivStream)
        btnConnect = findViewById(R.id.btnConnect)
        btnFlash = findViewById(R.id.btnFlash)
        tvZoom = findViewById(R.id.tvZoom)

        btnConnect.setOnClickListener {
            if (streaming) disconnect() else connect()
        }
        findViewById<Button>(R.id.btnSwitchCamera).setOnClickListener {
            sendCommand("/cmd?action=switch_camera")
        }
        btnFlash.setOnClickListener {
            flashOn = !flashOn
            btnFlash.text = if (flashOn) "闪光灯：开" else "闪光灯：关"
            sendCommand("/cmd?action=flash&value=" + if (flashOn) "on" else "off")
        }
        findViewById<Button>(R.id.btnTakePhoto).setOnClickListener { takePhoto() }

        findViewById<SeekBar>(R.id.seekZoom).setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvZoom.text = "变焦：$progress%"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val progress = seekBar?.progress ?: 0
                    sendCommand("/cmd?action=zoom&value=${progress / 100f}")
                }
            }
        )
    }

    private fun connect() {
        val base = baseUrl()
        if (base == null) {
            Toast.makeText(this, "请先输入被控端 IP", Toast.LENGTH_SHORT).show()
            return
        }
        streaming = true
        btnConnect.text = "断开"
        tvStatus.text = "连接中：$base …"
        streamThread = thread(start = true) {
            var failures = 0
            while (streaming) {
                try {
                    val bytes = httpGetBytes("$base/snapshot.jpg", 3000)
                    if (bytes != null && bytes.isNotEmpty()) {
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        failures = 0
                        runOnUiThread {
                            if (bitmap != null) ivStream.setImageBitmap(bitmap)
                            tvStatus.text = "已连接：$base，实时画面中"
                        }
                    } else {
                        failures++
                    }
                } catch (e: Exception) {
                    failures++
                    runOnUiThread {
                        tvStatus.text = "连接失败（$failures）：请确认同一 WiFi、被控端已开始推流、IP 没输错"
                    }
                    if (failures >= 10) {
                        runOnUiThread {
                            Toast.makeText(this, "连接失败，已停止", Toast.LENGTH_LONG).show()
                            disconnect()
                        }
                        break
                    }
                }
                try { Thread.sleep(120) } catch (_: InterruptedException) { break }
            }
        }
    }

    private fun disconnect() {
        streaming = false
        streamThread?.interrupt()
        streamThread = null
        btnConnect.text = "连接"
        tvStatus.text = "未连接"
    }

    private fun sendCommand(path: String) {
        val base = baseUrl() ?: return
        thread(start = true) {
            try {
                httpGetBytes("$base$path", 3000)
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "指令发送失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun takePhoto() {
        val base = baseUrl()
        if (base == null) {
            Toast.makeText(this, "请先输入被控端 IP 并连接", Toast.LENGTH_SHORT).show()
            return
        }
        tvStatus.text = "拍照中…"
        thread(start = true) {
            try {
                val bytes = httpGetBytes("$base/take_photo", 5000)
                if (bytes == null || bytes.isEmpty()) {
                    runOnUiThread { Toast.makeText(this, "拍照失败", Toast.LENGTH_SHORT).show() }
                    return@thread
                }
                val saved = saveToGallery(bytes)
                runOnUiThread {
                    if (saved) {
                        Toast.makeText(this, "已保存到相册：Pictures/RemoteCamera", Toast.LENGTH_LONG).show()
                        tvStatus.text = "拍照已保存到相册"
                    } else {
                        Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "拍照失败：${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun saveToGallery(jpeg: ByteArray): Boolean {
        return try {
            val name = "remote_camera_" +
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date()) + ".jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RemoteCamera")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return false
            contentResolver.openOutputStream(uri)?.use { it.write(jpeg) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun httpGetBytes(urlStr: String, timeoutMs: Int): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.requestMethod = "GET"
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                var n: Int
                while (input.read(buf).also { n = it } != -1) out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            conn?.disconnect()
        }
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }
}
