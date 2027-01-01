# Insta360 Wear

English | [简体中文](README.md)

Untested on other devices; issues may occur. Feedback via [issues](https://github.com/YYF1337/insta360-wear/issues).

Kotlin + Jetpack Compose, no official SDK / no native libraries — a minimal wrist-based Insta360 client for 32-bit, low-version Android devices.

| Metric | Value |
| --- | --- |
| Official package size | 1.6 GB+ |
| Release APK size | **1.46 MiB (1.53 MB)** |
| Size relative to official package | **0.10%** (vs 1.6 GB) |
| Size reduction | **99.90%** |

## Specs

| Item | Value |
| --- | --- |
| minSdk / targetSdk / compileSdk | 27 / 35 / 35 |
| ABI | `armeabi-v7a` |

## Features

Reimplemented from the official libraries:

| Module | Implementation |
| --- | --- |
| Connection | BLE scan → `GET_OPTIONS(WIFI_INFO)` → optional BLE 2.4 GHz switch → `WifiManager` join → TCP 6666; direct TCP |
| Device info | `GET_OPTIONS`: model, SN, UUID, activation time, firmware, battery, storage, Wi-Fi SSID/password/channel |
| Live preview | 360 dual-lens (`GET_OPTIONS` `focus_sensor=82→3`) auto-enters live-view for 1920×960@30 hardware decode; single-lens keeps the camera's own mode and streams 1024×576@30 without switching modes; >1080p streams trigger a live-view switch |
| Capture | `START_CAPTURE` / `STOP_CAPTURE`; `photo_sub_mode=SINGLE` + `TAKE_PICTURE` |
| Album | `GET_FILE_LIST`; 3-column big-icon grid, filters, multi-select, large preview, HTTP download, `DELETE_FILES` |
| Tools | Level gauge, GPS stats, generic BLE scan |
| Settings | Chinese/English, Light/Dark/System, Force 2.4 GHz |

## Connection

1. BLE scan 6 s (2.5 s cooldown), matching `0000be80` or name `^(X[3-6]|ONE|ACE|GO|INSTA360|SPHERE|NANO)(\s|\d|$|[-_])`.
2. GATT `BE80` (write `BE81`, notify `BE82`, MTU 256, 20 B chunks); sync `06 00 00 "syNceNdinS"`, keepalive `05 00 00` / 2 s.
3. `GET_OPTIONS(WIFI_INFO=36)` reads SSID/password/channel; if channel is outside `1–13` and Force 2.4 GHz is on, send `RESET_CAMERA_WIFI` (`0x7D`, `RestartWifi{restart_channel=6}`) and poll.
4. `WifiManager` join → disconnect BLE → TCP 6666; Force 2.4 GHz is locked on when `is5GHzBandSupported=false`.

## Protocol

- Frame: `[u32 len LE][payload]`; command `04 00 00 [u16 code LE] 02 [u24 seq] 80 00 00 [protobuf]`; stream `01 00 00 [subtype][...]`, `0x20` video / `0x30` gyro / `0x40` sensor, Annex B from offset 12.
- Codes: `START_LIVE_STREAM=1`, `STOP_LIVE_STREAM=2`, `TAKE_PICTURE=3`, `START_CAPTURE=4`, `STOP_CAPTURE=5`, `SET_OPTIONS=7`, `GET_OPTIONS=8`, `SET_PHOTOGRAPHY_OPTIONS=9`, `DELETE_FILES=12`, `GET_FILE_LIST=13`, `RESET_CAMERA_WIFI=125`.
- Preview: `GET_OPTIONS(40,41,82)` reads photo/video sub-modes and `focus_sensor`; only when `focus_sensor=3` (360 dual-lens) does it save the current mode and enter live-view: `SET_OPTIONS(video_sub_mode=41→12)` + `SET_PHOTOGRAPHY_OPTIONS(function_mode=3→1, record_resolution=31→2, video_bitrate=32→0)` + `START_LIVE_STREAM(resolution=2, resolution1=34, bitrate=40/40, gyro=1, source=2, client_type=2, previewStreamNum=0)`; the saved mode is restored on leaving preview/recording/photo. Single-lens (`focus_sensor=1/2`) sends no mode-switch commands and just calls `START_LIVE_STREAM` for the 1024×576 normal stream; if the camera sits in single-lens photo mode (no video stream) a timeout switches it back to normal video (single-lens preserved) and retries. SPS parse + slice reassembly + MediaCodec; SPS >1920×1088 drops the stream and requests live-view (max 2 attempts), no software decoding; TextureView 2× horizontal crop.
- Photo: stop stream → restore photo mode if in live-view → `photo_sub_mode=40→0` → `TAKE_PICTURE` (12 s timeout treated as saved) → return to normal video mode → resume preview (360 re-enters live-view automatically, single-lens streams normally). Video: leave live-view to normal video if needed → `START_CAPTURE` / `STOP_CAPTURE`.
- Media: `GET_FILE_LIST(2, 0, 50)`; HTTP `http://<host>:80<uri>` to `Android/data/com.insta360wear.app/files/Download/camera/`.

## Build

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

## Known Issues

1. No panorama stitching in 360° live preview; limited by on-device decode and compute, only one fisheye lens is displayed.

## License

MITNC-1.0, see [LICENSE](LICENSE).

## Related Project

[Insta360 Lite](https://github.com/YYF1337/insta360-lite)
