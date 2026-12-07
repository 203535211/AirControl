# 远程相机（局域网版）Android Demo

一台手机开相机推流，另一台手机在同一 WiFi 下远程看画面、切换摄像头、拍照、开关闪光灯、变焦。

**只做局域网测试版，不做外网穿透，不做 WebRTC 信令服务器，不上传任何画面到服务器。**

## 功能

| 端 | 功能 |
|---|---|
| 被控端（Host） | 后置摄像头默认开启，CameraX 采集，ImageAnalysis 每帧转 JPEG，内置 HTTP 服务器推流；屏幕显示本机局域网 IP 和端口；推流时启动前台服务，通知栏常驻“正在被远程查看相机” |
| 控制端（Viewer） | 输入被控端 IP 和端口连接，循环拉取画面实时显示；按钮：切换前后摄像头、拍照、开/关闪光灯、变焦滑杆；拍照后照片保存到控制端手机相册 Pictures/RemoteCamera |

## 技术实现（最简单能跑通的方案）

- 语言：Kotlin，Android Studio，minSdk 26，targetSdk 34，compileSdk 34
- 相机：CameraX 1.3.4（Preview + ImageAnalysis + ImageCapture）
- 推流：MJPEG over HTTP，内置轻量服务器 NanoHTTPD 2.3.2，端口 8080
  - 被控端：`ImageAnalysis`（1280×720，约 10fps）→ YUV_420_888 按 rowStride / pixelStride 转 NV21 → `YuvImage` 压成 JPEG → 放到 `CameraHub.latestJpeg`
  - 控制端：每 120ms 拉一次 `GET /snapshot.jpg`，解码成 Bitmap 显示在 ImageView；浏览器也可以直接打开 `http://IP:8080/stream.mjpeg` 看 MJPEG 流
- 指令：全部是 HTTP GET，不用 WebSocket、不用信令服务器
  - `GET /cmd?action=switch_camera` 切换前后摄像头
  - `GET /cmd?action=flash&value=on|off` 开/关闪光灯（`CameraControl.enableTorch`）
  - `GET /cmd?action=zoom&value=0.0..1.0` 变焦（`CameraControl.setLinearZoom`）
  - `GET /take_photo` 拍照，优先用 ImageCapture 拍一张（85% 质量），超时则返回最新帧，控制端收到 JPEG 后写入 MediaStore
  - `GET /status` 返回 JSON 状态，`GET /` 是简易网页
- 前台服务：`CameraStreamService`，`startForeground` + 通知渠道 `remote_camera_stream`，保活并合规提示
- 权限：CAMERA、INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE、FOREGROUND_SERVICE、FOREGROUND_SERVICE_CAMERA、POST_NOTIFICATIONS（Android 13+ 通知权限），相机和通知在运行时动态申请；`android:usesCleartextTraffic="true"`，否则局域网 HTTP 会被系统拦截

## 工程结构

```
RemoteCameraLan/
├── settings.gradle.kts
├── build.gradle.kts          # AGP 8.5.2 / Kotlin 1.9.24
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties  # Gradle 8.7
└── app/
    ├── build.gradle.kts      # CameraX 1.3.4 + NanoHTTPD 2.3.2
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/example/remotecamera/
        │   ├── MainActivity.kt          # 两个模式入口 + 权限申请
        │   ├── HostActivity.kt          # 被控端：CameraX + 推流开关
        │   ├── ViewerActivity.kt        # 控制端：拉流 + 指令 + 拍照保存相册
        │   ├── CameraStreamService.kt   # 前台服务 + 启动 HTTP 服务器
        │   ├── StreamServer.kt          # NanoHTTPD：/、/stream.mjpeg、/snapshot.jpg、/take_photo、/cmd、/status
        │   ├── CameraHub.kt             # 单例：最新帧 + 相机控制回调
        │   ├── YuvUtils.kt              # YUV_420_888 -> JPEG（含旋转）
        │   └── IpUtils.kt               # 取本机局域网 IPv4
        └── res/layout/
            ├── activity_main.xml
            ├── activity_host.xml
            └── activity_viewer.xml
```

## 怎么打开和编译

1. 用 Android Studio（建议 Hedgehog / Iguana 及以上，JDK 17）打开 `remote-camera-lan` 文件夹，等 Gradle 同步完成（首次需要联网下载依赖）。
2. 如果提示缺少 SDK 34，按提示安装 Android SDK Platform 34 和 Build-Tools。
3. 连接两台安卓手机（或一台手机 + 一台模拟器，模拟器需和手机在同一局域网，实测建议用两台真机），开启 USB 调试。
4. 点 Run（绿色三角），先装到被控端手机，再装到控制端手机。也可以 Build > Build Bundle(s) / APK(s) > Build APK(s) 生成 APK 后分别安装。

> 本机没有安装 JDK / Android SDK 时无法在命令行直接 `./gradlew assembleDebug`，请在 Android Studio 里编译。

## 怎么测试（同一 WiFi）

1. 两台手机连**同一个 WiFi**（不要用流量，不要开热点隔离，不要用公司访客网络隔离）。
2. 被控端手机：打开 App，点“我是被控端”，允许相机权限，点“开始推流”。
   - 屏幕会显示本机地址，例如 `192.168.1.5:8080`，通知栏出现“正在被远程查看相机”。
   - 也可以在电脑浏览器打开 `http://192.168.1.5:8080/` 验证流是否正常。
3. 控制端手机：打开 App，点“我是控制端”，输入被控端 IP（例如 `192.168.1.5`），端口 `8080`，点“连接”。
   - 画面每 120ms 刷新一次，延迟一般在 200~500ms，属正常范围。
4. 依次测试：切换摄像头（前后切换）、闪光灯开/关、拖变焦滑杆、点“拍照并保存到相册”，到控制端相册 Pictures/RemoteCamera 里查看照片。
5. 结束：控制端点“断开”，被控端点“停止推流”。

## 已知限制

- **仅局域网**：两台手机必须在同一 WiFi 下，不支持外网、不支持跨网段、不做 NAT 穿透。
- **延迟**：MJPEG + 轮询快照方案，延迟 200~500ms，画质 1280×720、约 10fps，不如 WebRTC 流畅，但胜在简单、依赖少、一定能跑通。
- **仅安卓**：iOS 系统不开放相机后台推流和远程控制，做不了同款被控端。
- **颜色**：YUV 转 NV21 已按 rowStride / pixelStride 处理，主流机型颜色正常；个别机型如偏色，可把 `ImageAnalysis` 质量从 70 调到 80，或改用 CameraX 的 `OUTPUT_IMAGE_FORMAT_RGBA_8888` 再转 JPEG。
- **后台**：被控端切到后台后 CameraX 预览会停，推流也会停，测试时请保持被控端 App 在前台。
- **安全**：局域网内任何人知道 IP:端口都能看画面、发指令，仅限自己测试使用，不要在公共 WiFi 下长期开推流。

## 下一步可以加什么（不在本次范围）

- 外网版：WebRTC + 信令服务器 + TURN 中继
- 录像：VideoCapture 录视频并回传
- 语音对讲：WebRTC 音频通道
- 连接密码：推流加一次性口令校验
