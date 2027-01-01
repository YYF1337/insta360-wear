# Insta360 Wear

English | [简体中文](README.md)

v`0.1.0` · Kotlin + Jetpack Compose · no official SDK / no native libs · MITNC-1.0

## Specs

| Item | Value |
| --- | --- |
| minSdk / targetSdk / compileSdk | 27 / 35 / 35 |
| ABI | `armeabi-v7a` |
| Version | `versionCode=1`, `versionName=0.1.0` |
| Gradle / AGP / Kotlin / Compose BOM | 8.14.3 / 8.9.1 / 2.3.20 / 2025.05.00 |
| Permissions | `INTERNET`, Wi-Fi state/change, `ACCESS_FINE/COARSE_LOCATION`, `BLUETOOTH(_ADMIN)` (≤30), `BLUETOOTH_SCAN/CONNECT` (31+) |

## Features

| Module | Implementation |
| --- | --- |
| Connection | BLE scan → `GET_OPTIONS(WIFI_INFO)` → optional BLE 2.4 GHz switch → `WifiManager` auto-join → TCP 6666; direct TCP and configurable host (default `192.168.42.1`) |
| Device info | `GET_OPTIONS`: model, SN, UUID, activation time, firmware, battery/charging, storage, Wi-Fi SSID/password/channel |
| Live preview | 1920×960@30 hardware decode via live-view flow, single-lens crop; >1080p streams degrade to IDR keyframe snapshots |
| Capture | `START_CAPTURE` / `STOP_CAPTURE`; `SET_OPTIONS(photo_sub_mode=SINGLE)` + `TAKE_PICTURE` |
| Album | `GET_FILE_LIST`; 3-column big-icon grid, filters, long-press multi-select, large preview, HTTP download, `DELETE_FILES` |
| Tools | Level gauge, GPS stats, generic BLE scan |
| Settings | Chinese/English, Light/Dark/System, Force 2.4 GHz toggle, About |

## Connection flow

1. Discovery BLE scan 6 s (2.5 s cooldown), filtered by `0000be80` service or name `^(X[3-6]|ONE|ACE|GO|INSTA360|SPHERE|NANO)(\s|\d|$|[-_])`; neutral placeholder until a device is found.
2. GATT `BE80`: write `BE81`, notify `BE82`, CCCD `2902`, `requestMtu(256)`, 20 B chunking with length-prefix reassembly; sync `06 00 00 "syNceNdinS"`, keepalive `05 00 00` / 2 s.
3. `GET_OPTIONS(WIFI_INFO=36)` returns SSID/password/channel; if channel is outside `1–13` and "Force 2.4 GHz" is on, send `RESET_CAMERA_WIFI` (`0x7D`, `RestartWifi{restart_channel=6}`) and poll until channel is in `1–13`.
4. Join the hotspot via `WifiManager` (open system Wi-Fi settings and wait if app-level toggle is blocked), release BLE, open TCP 6666.
5. "Force 2.4 GHz" off keeps the current channel ID; when `is5GHzBandSupported=false`, the toggle is locked on with a red hint.

## Protocol

- Frame: `[u32 len LE][payload]`; command `04 00 00 [u16 code LE] 02 [u24 seq] 80 00 00 [protobuf]`, 200 = OK, seq matched; stream `01 00 00 [subtype][...]`, `0x20` video / `0x30` gyro / `0x40` sensor, Annex B from offset 12.
- Codes: `START_LIVE_STREAM=1`, `STOP_LIVE_STREAM=2`, `TAKE_PICTURE=3`, `START_CAPTURE=4`, `STOP_CAPTURE=5`, `SET_OPTIONS=7`, `GET_OPTIONS=8`, `SET_PHOTOGRAPHY_OPTIONS=9`, `DELETE_FILES=12`, `GET_FILE_LIST=13`, `RESET_CAMERA_WIFI=125`.
- Preview: `SET_OPTIONS(video_sub_mode=41→12)` + `SET_PHOTOGRAPHY_OPTIONS(function_mode=3→1, record_resolution=31→2, video_bitrate=32→0)` + `START_LIVE_STREAM(resolution=2, resolution1=34, bitrate=40/40, gyro=1, source=2, client_type=2, previewStreamNum=0)`.
- Photo: stop stream → `exitLiveView(function_mode=6)` → `photo_sub_mode=40→0` → `TAKE_PICTURE` (12 s; timeout treated as saved) → resume preview. Video: `exitLiveView(function_mode=7)` → `START_CAPTURE` / `STOP_CAPTURE`.
- Decode: reassemble access units via `first_mb_in_slice` / HEVC first-slice flag, parse SPS size, feed MediaCodec; pixel area > `1920×1088` switches to IDR-only snapshots to avoid software-decoder stall; TextureView scaled 2× horizontally shows the left lens.
- Media: `GET_FILE_LIST(media_type=2, start=0, limit=50)`; download `http://<host>:80<uri>` to `Android/data/com.insta360wear.app/files/Download/camera/`.

## Build

JDK 17, Android SDK 35.

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

On Windows use `.\gradlew.bat`. Release is auto-signed when root `keystore.properties` (`storeFile`/`storePassword`/`keyAlias`/`keyPassword`) exists.

## Excluded

Firmware update, advanced device operations, MP4 export / panorama stitching, video editing, RTMP. `devSettings`/`devInfo` are placeholder pages.

## License

MIT + NO CLAUDE License (`MITNC-1.0`), see [LICENSE](LICENSE).

## Related Project

[Insta360 Lite](https://github.com/YYF1337/insta360-lite)
