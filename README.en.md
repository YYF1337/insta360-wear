# Insta360 Wear 0.2.0

A lightweight, unofficial Insta360 app for Android watches. Connect directly to your camera without a phone.

## Features

- **Remote capture** · The shutter now works over Bluetooth alone. Connect over Wi-Fi for live preview, lens switching and camera presets.
- **Album** · Preview and batch download files. New options include date filters, resumable downloads and video clip extraction.
- **On-watch editing** · The new photo and video editor supports cropping, color adjustments, joining clips, speed changes, 360° reframing, music and watermarks.
- **Activity tracking** · Import and export GPX tracks and overlay speed, distance or elevation on video.

**Navigation changes** · Edit replaces Device in the bottom bar. Device information and settings are available under Me. A single Nearby devices entry replaces the separate accessory shortcuts.

## Specs

| Version | Android | ABIs | Release APK |
| --- | --- | --- | --- |
| 0.2.0 | 8.1+ | `armeabi-v7a`, `arm64-v8a` | **2.01 MiB (2.10 MB)** |

The APK is **0.13%** of the official app's historical 1.6 GB reference size, a **99.87%** reduction.

Tested with an **OPPO Watch SE (OWW213)** and an **Insta360 X5**. Features vary by camera, lens and firmware.

## Screens

| Home | Me | Album |
| :---: | :---: | :---: |
| ![Connect a camera and browse sample photos](docs/watch/home-en.png) | ![Device management and theme settings](docs/watch/me-en.png) | ![Six sample photos in the local album](docs/watch/album-en.png) |

| Camera settings | Album search | Crop |
| :---: | :---: | :---: |
| ![Lens selection and shutter timer](docs/watch/lens.png) | ![Search by date and download status](docs/watch/search.png) | ![Crop a sailboat photo to a 3:4 portrait frame](docs/watch/crop.png) |

## Build

Use JDK 17 and Android SDK 35. On Windows, use `.\gradlew.bat`.

```bash
sh gradlew :app:assembleDebug
sh gradlew :app:assembleRelease
```

## License

MIT + NO CLAUDE License (`MITNC-1.0`)

**Want more features on your phone?** Try [Insta360 Lite](https://github.com/YYF1337/insta360-lite).
