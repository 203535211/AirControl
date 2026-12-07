package com.example.remotecamera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

/**
 * ImageProxy (YUV_420_888) -> JPEG。
 * 按 rowStride / pixelStride 正确拼成 NV21，再用 YuvImage 压缩；
 * 如有旋转角度再旋转 Bitmap。
 */
object YuvUtils {
    fun imageToJpeg(image: ImageProxy, quality: Int = 70): ByteArray? {
        return try {
            val width = image.width
            val height = image.height
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val yBuffer = yPlane.buffer.duplicate()
            val uBuffer = uPlane.buffer.duplicate()
            val vBuffer = vPlane.buffer.duplicate()
            yBuffer.rewind(); uBuffer.rewind(); vBuffer.rewind()

            val yRowStride = yPlane.rowStride
            val uvRowStride = uPlane.rowStride
            val uvPixelStride = uPlane.pixelStride

            val nv21 = ByteArray(width * height * 3 / 2)
            // Y 平面：逐行拷贝 width 个字节
            var pos = 0
            for (row in 0 until height) {
                yBuffer.position(row * yRowStride)
                yBuffer.get(nv21, pos, width)
                pos += width
            }
            // UV 平面：NV21 是 V、U 交错
            val uvHeight = height / 2
            for (row in 0 until uvHeight) {
                for (col in 0 until width / 2) {
                    val uIndex = row * uvRowStride + col * uvPixelStride
                    val vIndex = row * uvRowStride + col * uvPixelStride
                    val v = vBuffer.get(vIndex)
                    val u = uBuffer.get(uIndex)
                    nv21[pos++] = v
                    nv21[pos++] = u
                }
            }

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            val out = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, width, height), quality, out)
            var jpeg = out.toByteArray()

            val rotation = image.imageInfo.rotationDegrees
            if (rotation != 0) {
                val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                if (bitmap != null) {
                    val matrix = Matrix()
                    matrix.postRotate(rotation.toFloat())
                    val rotated = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                    )
                    val out2 = ByteArrayOutputStream()
                    rotated.compress(Bitmap.CompressFormat.JPEG, quality, out2)
                    jpeg = out2.toByteArray()
                    if (rotated != bitmap) rotated.recycle()
                    bitmap.recycle()
                }
            }
            jpeg
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
