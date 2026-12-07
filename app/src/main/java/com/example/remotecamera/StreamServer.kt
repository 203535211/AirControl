package com.example.remotecamera

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 被控端内置轻量 HTTP 服务器，端口默认 8080，仅局域网。
 *
 * 接口：
 *  GET /                 简易网页（浏览器可看 /stream.mjpeg）
 *  GET /stream.mjpeg     MJPEG 流，multipart/x-mixed-replace
 *  GET /snapshot.jpg     最新一帧 JPEG（控制端 App 循环拉这个）
 *  GET /take_photo       触发拍照，返回一张 JPEG（优先 ImageCapture，否则返回最新帧）
 *  GET /cmd?action=switch_camera
 *  GET /cmd?action=flash&value=on|off
 *  GET /cmd?action=zoom&value=0.0..1.0
 *  GET /status           JSON 状态
 */
class StreamServer(port: Int = 8080) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        return try {
            when {
                uri == "/" -> newFixedLengthResponse(
                    Response.Status.OK, "text/html; charset=utf-8",
                    "<html><body><h2>远程相机（局域网版）</h2>" +
                        "<img src=\"/stream.mjpeg\" style=\"width:100%\"/>" +
                        "<p>仅局域网测试。</p></body></html>"
                )
                uri == "/snapshot.jpg" -> {
                    val jpeg = CameraHub.latestJpeg
                        ?: return newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, "text/plain", "no frame yet")
                    val resp = newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(jpeg), jpeg.size.toLong())
                    resp.addHeader("Access-Control-Allow-Origin", "*")
                    resp.addHeader("Cache-Control", "no-cache")
                    resp
                }
                uri == "/take_photo" -> {
                    val jpeg = takePhotoBlocking()
                        ?: return newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, "text/plain", "take photo failed")
                    val resp = newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(jpeg), jpeg.size.toLong())
                    resp.addHeader("Access-Control-Allow-Origin", "*")
                    resp
                }
                uri == "/stream.mjpeg" -> {
                    val resp = newChunkedResponse(
                        Response.Status.OK,
                        "multipart/x-mixed-replace; boundary=frame",
                        MjpegInputStream()
                    )
                    resp.addHeader("Access-Control-Allow-Origin", "*")
                    resp.addHeader("Cache-Control", "no-cache")
                    resp
                }
                uri == "/cmd" -> handleCommand(session)
                uri == "/status" -> {
                    val facing = if (CameraHub.lensFacing == androidx.camera.core.CameraSelector.LENS_FACING_FRONT) "front" else "back"
                    val json = "{\"streaming\":true,\"facing\":\"$facing\",\"flash\":${CameraHub.flashOn},\"zoom\":${CameraHub.zoomRatio}}"
                    newFixedLengthResponse(Response.Status.OK, "application/json", json)
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
            }
        } catch (e: Exception) {
            e.printStackTrace()
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "error: ${e.message}")
        }
    }

    private fun handleCommand(session: IHTTPSession): Response {
        val params = session.parameters
        val action = params["action"]?.firstOrNull().orEmpty()
        when (action) {
            "switch_camera" -> CameraHub.onSwitchCamera?.invoke()
            "flash" -> {
                val on = params["value"]?.firstOrNull() == "on"
                CameraHub.onFlash?.invoke(on)
            }
            "zoom" -> {
                val v = params["value"]?.firstOrNull()?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f
                CameraHub.onZoom?.invoke(v)
            }
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json", "{\"ok\":true,\"action\":\"$action\"}")
    }

    /** 优先用 ImageCapture 拍一张高清图，最多等 2.5 秒；超时/未实现则返回最新帧。 */
    private fun takePhotoBlocking(): ByteArray? {
        val handler = CameraHub.onTakePhoto
        if (handler == null) return CameraHub.latestJpeg
        val latch = CountDownLatch(1)
        var result: ByteArray? = null
        handler { jpeg ->
            result = jpeg
            latch.countDown()
        }
        latch.await(2500, TimeUnit.MILLISECONDS)
        return result ?: CameraHub.latestJpeg
    }

    /** 把最新帧不断拼成 MJPEG multipart 流。 */
    private class MjpegInputStream : InputStream() {
        private var buffer: ByteArray = ByteArray(0)
        private var pos = 0

        private fun refill(): Boolean {
            val jpeg = CameraHub.latestJpeg ?: run {
                try { Thread.sleep(100) } catch (_: InterruptedException) { return false }
                return false
            }
            val header = ("--frame\r\nContent-Type: image/jpeg\r\n" +
                "Content-Length: ${jpeg.size}\r\n\r\n").toByteArray(Charsets.UTF_8)
            val footer = "\r\n".toByteArray(Charsets.UTF_8)
            buffer = header + jpeg + footer
            pos = 0
            try { Thread.sleep(100) } catch (_: InterruptedException) { return false }
            return true
        }

        override fun read(): Int {
            if (pos >= buffer.size) {
                if (!refill()) return -1
                if (pos >= buffer.size) return -1
            }
            return buffer[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= buffer.size) {
                if (!refill()) return -1
            }
            val n = minOf(len, buffer.size - pos)
            if (n <= 0) return -1
            System.arraycopy(buffer, pos, b, off, n)
            pos += n
            return n
        }
    }
}
