# Insta360 Wear

[English](README.en.md) | 简体中文

未测试其他设备，可能会出现一些问题，欢迎反馈 [issue](https://github.com/YYF1337/insta360-wear/issues)。

Kotlin + Jetpack Compose，无官方 SDK / 无原生库，针对 32 位低版本安卓设备打造的极简腕上 Insta360。

| 指标 | 数值 |
| --- | --- |
| 官方安装包大小 | 1.6 GB+ |
| 本项目 Release 包大小 | **1.46 MiB（1.53 MB）** |
| 体积占比 | **0.10%**（按 1.6 GB 计） |
| 体积缩减比例 | **99.90%** |

## 规格

| 项 | 值 |
| --- | --- |
| minSdk / targetSdk / compileSdk | 27 / 35 / 35 |
| ABI | `armeabi-v7a` |

## 功能

根据官方库重写以下功能：

| 模块 | 实现 |
| --- | --- |
| 连接 | BLE 扫描 → `GET_OPTIONS(WIFI_INFO)` → 必要时 BLE 切 2.4 GHz → `WifiManager` 入网 → TCP 6666；直连 TCP |
| 设备信息 | `GET_OPTIONS`：型号、SN、UUID、激活时间、固件、电量、存储、Wi-Fi SSID/密码/信道 |
| 实时预览 | 360 双镜头（`GET_OPTIONS` `focus_sensor=82→3`）自动进入 live-view 流程 1920×960@30 硬解；单镜头保持相机原模式直取 1024×576@30，不切换相机模式；>1080p 流触发 live-view 切换 |
| 拍摄 | `START_CAPTURE` / `STOP_CAPTURE`；`photo_sub_mode=SINGLE` + `TAKE_PICTURE` |
| 相册 | `GET_FILE_LIST`；3 列大图标网格、筛选、多选、大图预览、HTTP 下载、`DELETE_FILES` |
| 工具 | 水平仪、GPS 统计、通用 BLE 扫描 |
| 设置 | 中/英、浅/深/跟随系统、强制 2.4 GHz |

## 连接

1. BLE 扫描 6 s（2.5 s 冷却），匹配 `0000be80` 或名称 `^(X[3-6]|ONE|ACE|GO|INSTA360|SPHERE|NANO)(\s|\d|$|[-_])`。
2. GATT `BE80`（写 `BE81`、通知 `BE82`、MTU 256、20 B 分片）；同步 `06 00 00 "syNceNdinS"`，心跳 `05 00 00` / 2 s。
3. `GET_OPTIONS(WIFI_INFO=36)` 读 SSID/密码/信道；信道不在 `1–13` 且强制 2.4 GHz 开启时发 `RESET_CAMERA_WIFI`（`0x7D`, `RestartWifi{restart_channel=6}`）并轮询。
4. `WifiManager` 入网 → 断 BLE → TCP 6666；`is5GHzBandSupported=false` 时强制 2.4 GHz 锁定开启。

## 协议

- 帧：`[u32 len LE][payload]`；命令 `04 00 00 [u16 code LE] 02 [u24 seq] 80 00 00 [protobuf]`；流 `01 00 00 [subtype][...]`，`0x20` 视频、`0x30` 陀螺仪、`0x40` 传感器，Annex B 自偏移 12 起。
- 码：`START_LIVE_STREAM=1`, `STOP_LIVE_STREAM=2`, `TAKE_PICTURE=3`, `START_CAPTURE=4`, `STOP_CAPTURE=5`, `SET_OPTIONS=7`, `GET_OPTIONS=8`, `SET_PHOTOGRAPHY_OPTIONS=9`, `DELETE_FILES=12`, `GET_FILE_LIST=13`, `RESET_CAMERA_WIFI=125`。
- 预览：`GET_OPTIONS(40,41,82)` 读取拍照/录像子模式与 `focus_sensor`；仅当 `focus_sensor=3`（360 双镜头）时保存原模式并进入 live-view：`SET_OPTIONS(video_sub_mode=41→12)` + `SET_PHOTOGRAPHY_OPTIONS(function_mode=3→1, record_resolution=31→2, video_bitrate=32→0)` + `START_LIVE_STREAM(resolution=2, resolution1=34, bitrate=40/40, gyro=1, source=2, client_type=2, previewStreamNum=0)`，退出预览/录像/拍照后按保存的模式恢复。单镜头（`focus_sensor=1/2`）不发送任何模式切换命令，直接 `START_LIVE_STREAM` 取 1024×576 正常流；若相机处于单镜头拍照模式（无视频流）则超时后切回正常录像模式（保持单镜头）再取流。SPS 解析 + slice 重组 + MediaCodec；SPS >1920×1088 时丢弃该流并请求切 live-view（最多 2 次），不启用软解；TextureView 横向 2× 裁切。
- 拍照：停流 → 若在 live-view 则恢复为拍照模式 → `photo_sub_mode=40→0` → `TAKE_PICTURE`（12 s 超时按已保存）→ 切回正常录像模式 → 恢复预览（360 自动重新进入 live-view，单镜头直接取正常流）。录像：在 live-view 时恢复为正常录像模式 → `START_CAPTURE` / `STOP_CAPTURE`。
- 媒体：`GET_FILE_LIST(2, 0, 50)`；HTTP `http://<host>:80<uri>` 下载至 `Android/data/com.insta360wear.app/files/Download/camera/`。

## 构建

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

## 已知问题

1. 360° 实时预览不做全景拼接；受腕上设备解码与算力限制，仅显示单侧鱼眼镜头。

## 许可证

MITNC-1.0，见 [LICENSE](LICENSE)。

## 相关项目

[Insta360 Lite](https://github.com/YYF1337/insta360-lite)
