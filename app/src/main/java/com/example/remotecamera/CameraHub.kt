package com.example.remotecamera

import androidx.camera.core.CameraSelector

/**
 * 被控端相机状态的单例中转站。
 * HostActivity 把最新一帧 JPEG 和相机控制回调放进来，
 * StreamServer（HTTP 服务线程）从这里读帧、发指令。
 * 只做局域网测试，不做任何外网传输。
 */
object CameraHub {
    @Volatile
    var latestJpeg: ByteArray? = null

    @Volatile
    var latestJpegTime: Long = 0L

    @Volatile
    var lensFacing: Int = CameraSelector.LENS_FACING_BACK

    @Volatile
    var flashOn: Boolean = false

    @Volatile
    var zoomRatio: Float = 0f

    /** 被控端收到“切换摄像头”时执行，由 HostActivity 赋值 */
    var onSwitchCamera: (() -> Unit)? = null

    /** 参数 true=开闪光灯 / false=关 */
    var onFlash: ((Boolean) -> Unit)? = null

    /** 参数 0f..1f 线性变焦 */
    var onZoom: ((Float) -> Unit)? = null

    /**
     * 拍照回调：参数是“拍完后把 JPEG 回传”的回调。
     * HostActivity 用 ImageCapture 实现；若未赋值，服务端直接返回 latestJpeg。
     */
    var onTakePhoto: (((ByteArray?) -> Unit) -> Unit)? = null

    fun setFrame(jpeg: ByteArray) {
        latestJpeg = jpeg
        latestJpegTime = System.currentTimeMillis()
    }
}
