package com.example.remotecamera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 前台服务：保活 + 启动内置 HTTP 服务器。
 * 通知栏常驻显示“正在被远程查看相机”，这是合规要求，
 * 也是防止系统杀掉推流进程的关键。
 */
class CameraStreamService : Service() {

    companion object {
        const val CHANNEL_ID = "remote_camera_stream"
        const val NOTIFICATION_ID = 1001
        const val PORT = 8080
        const val ACTION_START = "com.example.remotecamera.ACTION_START"
        const val ACTION_STOP = "com.example.remotecamera.ACTION_STOP"
    }

    private var server: StreamServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        if (server == null) {
            try {
                server = StreamServer(PORT)
                server?.start()
            } catch (e: Exception) {
                e.printStackTrace()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val ip = IpUtils.getLanIp() ?: "未知"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("正在被远程查看相机")
            .setContentText("局域网推流中：$ip:$PORT，仅同一 WiFi 可访问")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "远程相机推流",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "被控端推流时常驻通知" }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        try { server?.stop() } catch (_: Exception) { }
        server = null
        super.onDestroy()
    }
}
