# Insta360 Wear 0.2.0

一款轻量的非官方 Insta360 安卓手表应用。手表直连相机，无需手机中转。

## 主要功能

- **遥控拍摄**　新增纯蓝牙快门。连接 Wi-Fi 后可实时取景、切换镜头和保存常用参数。
- **相册管理**　支持预览和批量下载，新增按日期搜索、断点续传和视频片段截取。
- **本地剪辑**　新增照片和视频编辑，支持裁切、调色、拼接、变速、全景运镜、配乐和水印。
- **运动记录**　新增 GPX 导入导出，可在视频上叠加速度、里程或海拔。

**入口调整**　底栏「设备」改为「剪辑」，设备信息和设置可从「我的」打开。移除重复的配件入口，统一为「附近的蓝牙设备」。

## 规格

| 版本 | Android | ABI | Release APK |
| --- | --- | --- | --- |
| 0.2.0 | 8.1+ | `armeabi-v7a`、`arm64-v8a` | **2.01 MiB（2.10 MB）** |

按官方 APP 的历史参考值 1.6 GB 计算，包体积约为其 **0.13%**，缩减 **99.87%**。

实测设备为 **OPPO Watch SE（OWW213）** 和 **Insta360 X5**。可用功能随相机型号、镜头和固件而异。

## 界面

| 首页 | 我的 | 相册 |
| :---: | :---: | :---: |
| ![连接相机和浏览示例图片](docs/watch/home.png) | ![设备管理和主题设置](docs/watch/me.png) | ![本地相册中的六张示例图片](docs/watch/album.png) |

| 拍摄设置 | 相册搜索 | 画面裁切 |
| :---: | :---: | :---: |
| ![切换镜头和设置倒计时](docs/watch/lens.png) | ![按日期和下载状态查找作品](docs/watch/search.png) | ![将帆船照片裁成 3:4 竖幅](docs/watch/crop.png) |

## 构建

JDK 17、Android SDK 35。Windows 使用 `.\gradlew.bat`。

```bash
sh gradlew :app:assembleDebug
sh gradlew :app:assembleRelease
```

## 许可证

MIT + NO CLAUDE License（`MITNC-1.0`）

---

**需要手机上、更多功能的 APP？** 试试 [Insta360 Lite](https://github.com/YYF1337/insta360-lite)。
