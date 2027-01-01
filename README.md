# Insta360 Wear

[English](README.en.md) | 简体中文

v`0.1.0` · Kotlin + Jetpack Compose · 无官方 SDK / 无原生库 · MITNC-1.0

## 规格

| 项 | 值 |
| --- | --- |
| minSdk / targetSdk / compileSdk | 27 / 35 / 35 |
| ABI | `armeabi-v7a` |
| 版本 | `versionCode=1`, `versionName=0.1.0` |
| Gradle / AGP / Kotlin / Compose BOM | 8.14.3 / 8.9.1 / 2.3.20 / 2025.05.00 |
| 权限 | `INTERNET`, Wi-Fi state/change, `ACCESS_FINE/COARSE_LOCATION`, `BLUETOOTH(_ADMIN)` (≤30), `BLUETOOTH_SCAN/CONNECT` (31+) |

## 功能

| 模块 | 实现 |
| --- | --- |
| 连接 | BLE 扫描 → `GET_OPTIONS(WIFI_INFO)` → 必要时 BLE 切 2.4 GHz → `WifiManager` 自动入网 → TCP 6666；另保留直连 TCP 与可配置主机（默认 `192.168.42.1`） |
| 设备信息 | `GET_OPTIONS`：型号、SN、UUID、激活时间、固件、电量/充电、存储、Wi-Fi SSID/密码/信道 |
| 实时预览 | live-view 流程下 1920×960@30 硬件解码，单镜头显示；>1080p 流降级为 IDR 关键帧快照 |
| 拍摄 | 录像 `START_CAPTURE/STOP_CAPTURE`；拍照 `SET_OPTIONS(photo_sub_mode=SINGLE)` + `TAKE_PICTURE` |
| 相册 | `GET_FILE_LIST`；3 列大图标网格、筛选、长按多选、大图预览、HTTP 下载、`DELETE_FILES` |
| 工具 | 水平仪、GPS 统计、通用 BLE 扫描 |
| 设置 | 中/英、浅/深/跟随系统、强制 2.4 GHz 开关、关于页 |

## 连接流程

1. 发现页 BLE 扫描 6 s（2.5 s 冷却），过滤 `0000be80` 服务或名称 `^(X[3-6]|ONE|ACE|GO|INSTA360|SPHERE|NANO)(\s|\d|$|[-_])`；未发现设备时不预设机型图。
2. GATT `BE80`：写 `BE81`、通知 `BE82`、CCCD `2902`、`requestMtu(256)`、20 B 分片与按长度重组；同步 `06 00 00 "syNceNdinS"`，心跳 `05 00 00` / 2 s。
3. `GET_OPTIONS(WIFI_INFO=36)` 读 SSID/密码/信道；信道不在 `1–13` 且「强制 2.4 GHz」开启时，发 `RESET_CAMERA_WIFI`（`0x7D`，`RestartWifi{restart_channel=6}`）并轮询至落入 `1–13`。
4. `WifiManager` 加入热点（Wi-Fi 关闭且系统禁止应用开启时拉起系统 Wi-Fi 设置并等待），释放 BLE 后建 TCP 6666。
5. 「强制 2.4 GHz」关闭时不改 channel ID；`is5GHzBandSupported=false` 时开关锁定开启并显示红字提示。

## 协议

- 帧：`[u32 len LE][payload]`；命令 `04 00 00 [u16 code LE] 02 [u24 seq] 80 00 00 [protobuf]`，200 为成功，seq 匹配；流包 `01 00 00 [subtype][...]`，`0x20` 视频 / `0x30` 陀螺仪 / `0x40` 传感器，视频 Annex B 自偏移 12 起。
- 常用码：`START_LIVE_STREAM=1`, `STOP_LIVE_STREAM=2`, `TAKE_PICTURE=3`, `START_CAPTURE=4`, `STOP_CAPTURE=5`, `SET_OPTIONS=7`, `GET_OPTIONS=8`, `SET_PHOTOGRAPHY_OPTIONS=9`, `DELETE_FILES=12`, `GET_FILE_LIST=13`, `RESET_CAMERA_WIFI=125`。
- 预览：`SET_OPTIONS(video_sub_mode=41→12)` + `SET_PHOTOGRAPHY_OPTIONS(function_mode=3→1, record_resolution=31→2, video_bitrate=32→0)` + `START_LIVE_STREAM(resolution=2, resolution1=34, bitrate=40/40, gyro=1, source=2, client_type=2, previewStreamNum=0)`。
- 拍照：停流 → `exitLiveView(function_mode=6)` → `photo_sub_mode=40→0` → `TAKE_PICTURE`（12 s，超时按已保存处理）→ 恢复预览。录像：`exitLiveView(function_mode=7)` → `START_CAPTURE` / `STOP_CAPTURE`。
- 解码：按 `first_mb_in_slice` / HEVC 首片标志重组访问单元，SPS 解析分辨率后送 MediaCodec；像素面积 > `1920×1088` 时只送 IDR 帧避免软解卡死；TextureView 横向 2× 裁切显示左侧镜头。
- 媒体：`GET_FILE_LIST(media_type=2, start=0, limit=50)`；文件经 `http://<host>:80<uri>` 下载至 `Android/data/com.insta360wear.app/files/Download/camera/`。

## 构建

JDK 17、Android SDK 35。

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Windows 用 `.\gradlew.bat`。存在根目录 `keystore.properties`（`storeFile`/`storePassword`/`keyAlias`/`keyPassword`）时 Release 自动签名。

## 不包含

固件升级、复杂设备操作、MP4 导出 / 全景拼接、视频剪辑、RTMP。`devSettings`/`devInfo` 为占位页。

## 许可证

MIT + NO CLAUDE License (`MITNC-1.0`)，见 [LICENSE](LICENSE)。

## 相关项目

[Insta360 Lite](https://github.com/YYF1337/insta360-lite)
