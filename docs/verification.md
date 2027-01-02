# 0.2.0 验证记录 · Verification

[简体中文](../README.md) · [English](../README.en.md)

## 实机范围 · Hardware coverage

测试手表为 OPPO Watch SE（OWW213），Android 8.1（API 27），32 位 ARM，372 × 430 像素。测试相机为 Insta360 X5。相机的模式和选项取决于镜头、固件和当前预设。

| 项目 · Check | 结果 · Observed result |
| --- | --- |
| 蓝牙与 Wi-Fi · Connectivity | 在手表上发现 X5，经 BLE 获取热点信息，接入 2.4 GHz 频道 6。已在热点上验证 TCP 直连。部分手表系统会关闭 Wi-Fi，需在系统设置里重新开启。 |
| 拍摄 · Capture | 早期联调在后镜头完成一次普通拍照和一次约 3.24 秒的录像。照片与低码率视频副本已下载，测试原片保留。后续参数面板与取景复测没有再次触发快门。 |
| 切换镜头 · Lens selection | 实际从后镜头切到前镜头，再到 360°，最后读回后镜头。全景取景的翻转和双鱼眼原始画面是显示选项。 |
| 模式恢复 · Mode restoration | 后镜头普通录像取景 1024 × 576，切换拍照取景 832 × 832。正常退出后读回普通录像、后镜头、相机空闲。 |
| 参数表 · Shooting profiles | 早期现场识别单镜头 5 种、全景 10 种。用保存的同一固件参数表重放后，现能识别单镜头 5 种、全景 12 种。普通录像分别解析 34 和 20 个分辨率 / 帧率组合。后镜头读过全部 5 种模式的设置。机内自拍参数表列出 0、3、5、10、15 秒。未逐项写入真实设备。 |
| 相册 · Album | 实测 JPG、LRV、MP4 三个文件的远端缩略图，第二轮分别约 111、260、222 ms。手表离线读取试拍 JPG 和 LRV 的内嵌封面。照片缩略图与采样原图的平均每通道绝对误差约 3.51 / 255。 |
| 回放 · Playback | X5 试拍 LRV 经 HTTP Range 回放。一次记录首帧约 2.21 秒，播放约 3.24 秒，共 9 次请求。这是一段短片的单次结果。 |
| 离线编辑 · Offline edit | X5 方形试拍 JPEG 在表上渲染为 1280 × 720 测试副本。投影、剪辑、音轨、运动数据和断流重试另用生成素材验证。 |

The X5 checks covered BLE discovery, Wi-Fi and direct TCP, a rear photo and short recording, front/rear/360° selection, mode restoration, profile reads, three remote covers and playback of a short LRV. Replaying this firmware's saved profiles increased recognized 360° modes from 10 to 12. The picture and recording were taken earlier in development. Later preview checks did not fire the shutter. Neither Dashcam nor Gimbal recording was started on the X5. The times above are observations on one watch and camera.

## 兼容性 · Compatibility

- **X5** 可读回当前镜头和参数表。行车记录与云台录像仅在当前镜头报告匹配参数表时开放，未在实机开录。循环录制和行车记录可能覆盖素材，启动前会确认。机内延时写入、读回与延时快门保护使用回环相机测试。
- **其他机型** 可通过蓝牙或已有的相机热点连接。未返回可用参数表时，APP 尝试读取通用模式和设置。相机出现在扫描页无法证明其支持全部控制、媒体或预览功能。
- **32 位手表** 上实测 MediaCodec 和 OpenGL ES。设备能否解码某个文件还取决于分辨率、帧率、编码类型及系统实现。64 位 ARM 设备尚未实测。
- **光学与时钟** 使用近似投影，无法替代逐台相机的光学校准。相机与手表时间可能不同，日期分组使用文件名中的相机时间。仪表盘需要用户选取本地轨迹并核对起点。
- **数据保护** 本次验证没有执行相机文件删除、格式化、激活或升级固件。测试不改相机时钟。未测试破坏性操作。不要把真机照片、序列号、GPX、热点信息或跟设备绑定的签名文件提交到仓库。

Other cameras use capability queries with a compatibility fallback. No other model or 64-bit watch has been physically verified. Projection is approximate. Device clocks may differ. Camera deletion, formatting, activation and firmware updates were excluded from field testing. Keep test media, GPX files, device identifiers, network information and signing material private.

## 自动测试 · Tests

0.2.0 已通过 120 项 JVM 测试和 70 项 OPPO Watch SE 设备测试，设备全套用时 308.142 秒。Debug 与 Release 静态检查均为 0 个错误，分别有 46 和 32 个警告，主要涉及依赖版本、未用资源、相同图标与存储空间查询。设备测试使用 Debug 包，随后用相同开发签名原地覆盖安装 R8 精简 Release 并启动进入主界面。

| 交付核验 · Installed build | 结果 · Result |
| --- | --- |
| 安装包 | 0.2.0（versionCode 2），2,104,411 字节，APK v2 签名验证通过。本机开发签名仅供自用。 |
| 架构与内容 | `armeabi-v7a`、`arm64-v8a`，minSdk 27、targetSdk 35。已检查包清单，未包含四个测试素材。 |
| APK SHA-256 | `e256a186182cd3049692f378da9b65ee5e7e699042bff8e2bdcf15e6c5835977`，与 OPPO Watch SE 上已安装的 base.apk 一致。 |
| 应用与数据 | 覆盖前后应用编号、首次安装时间、原有 4 件作品的合并 SHA-256 一致，Wi-Fi 保持关闭。未卸载或清空数据。 |

The local build passed 120 JVM tests and 70 device tests on the OPPO Watch SE (OWW213). Debug and Release lint found zero errors and 46 and 32 warnings respectively. The device suite used Debug. The smaller Release was installed in place with the same development signing key, launched and matched the APK digest above. All four pre-existing works retained the same combined digest.

常规设备测试运行在手表上，使用本机回环网络和生成的画面、音频与轨迹。测试包的 `sound.mp4`、`reordered.mp4`、`portrait.mp4` 和 `dual.hevc` 不会打入 Release。以下命令假设只接入一台已授权的测试设备。多台设备请用 `adb -s` 指定目标。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.insta360wear.app.test/androidx.test.runner.AndroidJUnitRunner
```

| 套件 · Suite | 检查内容 · Coverage |
| --- | --- |
| JVM | 二进制帧、协议编解码、参数依赖与常用参数预检、曝光、快门保护、媒体文件、4,501 个文件的配对与日期索引、封面与 Range 续传、文件夹复制与取消、草稿版本、撤销重做、裁切边界、投影、时间轴、轨迹与时间对齐 |
| WatchIntegrationTest | 本机回环相机、两段倒计时、存储卡异常、机身按键与模式竞争、临时取景模式恢复、断线重连、分页、H.264 / HEVC 预览、隐藏控制栏、高光占比与不带辅助图层的截帧 |
| WatchLayoutTest | 中英文与窄屏、参数槽保存及恢复、录制锁和标记、行车确认、226 条文件的批量翻页与失败重试、4,501 个文件的日期排序与多选、缩略图时间轴、拖动裁切、32 段调序与区间保留、草稿恢复、撤销重做、导出参数、配乐、调色、水印和运镜 |
| MediaUiTest / TransferDeviceTest | 旋转和变速预览、全屏与滑动切换、远端回放、LRV 配对、下载原片与片段、请求范围、取消与重试、同名文件、重连校验和只读分享授权 |
| ProjectionDeviceTest / MotionDeviceTest | JPEG 投影、单镜头去畸变、双鱼眼、运镜、跨接缝跟踪、精确剪辑、音画时长、调色和静音变速 |
| CropDeviceTest | 用四个不同亮度的区域对照 Canvas、OpenGL、JPEG 和 H.264 抽帧，核对中心和边缘、镜像、编辑器旋转、原始旋转标记、原声音轨和竖屏二次编辑 |
| ExportQualityTest | 将 30 fps 含音频的合成片段按 24、25、30 fps 上限转码，验证 854×480、480×854、1920×1080、1080×1920 和 1080×1080 的实际尺寸、帧数、递增时间戳、时长和音轨 |
| LensPairDeviceTest | 用标准视频容器生成两文件及单文件两路方形轨道，验证提取、合成、交换左右和拒绝不同步输入。未覆盖高分辨率专有 INSV |
| MusicDeviceTest | 用合成 WAV 和 AAC 验证音量、循环、淡入淡出、不同速度下的音轨时长和频率、音频提前截断、含 B 帧视频的音轨结尾。直接解码成片采样，无需外放 |
| StatsOverlayDeviceTest | 用生成的 GPX 检查分段、导入和源文件变更，从 MP4 抽帧检查仪表盘和水印在记录段与暂停段的显示 |

系统分享只检查所选作品的内容地址、读取权限与类型，没有实际发送给其他应用。另存文件夹使用内存模拟文件提供方验证重名、取消和写入失败，不向测试手表的公共目录写入作品。测试截图仅含模拟相机和合成素材。

| 曝光辅助 · Exposure | 常用参数 · Presets | 查找作品 · Search | 画面裁切 · Crop |
| --- | --- | --- | --- |
| ![高光占画面一半](watch/meter.png) | ![应用参数前核对变化](watch/presets.png) | ![按拍摄日期查找](watch/search.png) | ![移动取景框与网格](watch/crop.png) |

模拟相机验证了在两个设置之间切换、只恢复可写入的拍摄参数、修改失败时停止。相册批量读取中途停止后保留已读页，第四页拒绝后从该页继续。曝光测试使用一半为亮白色的 576 × 320 视频，手表显示 50%，截帧保留原宽高比与上下边缘。未用这些测试向真实 X5 写入预设或触发快门。

### 大相册与导出 · Large albums and exports

- 在 OPPO Watch SE 上对回环相机读取 91 页共 4,501 项。合并 1,500 份 LRV 后显示 3,001 项，按一天搜索含副本的 1,125 项并全选。只对唯一有本地记录的文件发出 1 次 HEAD，未请求原片。
- 两个封面命令返回空数据时，2 MiB 的合成照片通过 3 次 Range 读取 212,008 字节，显示 220×110 的内嵌封面。显式下载并清除内存缓存后，缩略图与大图直接使用已核验的本地文件。这个结果不代表每张照片都有内嵌封面。
- 将 1080×1920 合成素材调色后输出 720×1280，重新导入并旋转、加水印，抽帧检查左右亮度。原片旋转标记与编辑器旋转分别验证过，仪表盘和水印保持正向。最高档用 1.2 秒的合成片段验证，未验证长时间 1080p 编码的发热和续航。

| 画质与体积估算 · Quality | 旋转后抽帧 · Rotated output |
| --- | --- |
| ![高画质导出参数](watch/quality.png) | ![竖屏仪表盘与水印](watch/portrait.png) |

The watch read 91 simulated pages, grouped 1,500 proxy files and checked one existing download. A 2 MiB fixture required 212,008 bytes to recover an embedded cover. Portrait video could be edited again after export. The 1080p checks used short synthetic clips and do not measure sustained encoding performance or battery life.

| 时间轴 · Filmstrip | 撤销重做 · Editor | 配乐参数 · Soundtrack | 导出抽帧 · Exported frame |
| --- | --- | --- | --- |
| ![放大到一秒](watch/filmstrip.png) | ![预览和草稿](watch/undo.png) | ![合成音调](watch/music.png) | ![自定义水印与运动仪表盘](watch/label.png) |

The ordinary Android tests use local loopback peers and generated media on the watch. They do not require a camera. Sharing checks only inspect permissions and URIs. A simulated folder tests copy operations without writing to a public directory. The two-lens fixtures use standard containers and do not establish support for high-resolution proprietary formats. Check the runner's final `OK` and test count, since a successful ADB invocation alone does not establish a passing test.

## 可选真机检查 · Optional field checks

`app/src/fieldTest` 默认不编译。仅在测试设备已加入本人相机热点、确认机型并征得使用者同意后运行。明确选择某一测试类。带 `-e preview temporary` 的检查会短暂切换相机模式，请保持相机待机，结束后核对机身显示。

```powershell
.\gradlew.bat -PwearFieldTest=true :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.insta360wear.app.CameraCapabilitiesFieldTest -e model X5 com.insta360wear.app.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class com.insta360wear.app.CameraLensFieldTest -e model X5 -e preview temporary com.insta360wear.app.test/androidx.test.runner.AndroidJUnitRunner
```

- `CameraCapabilitiesFieldTest` 读取镜头参数及模式。可用 `-e clips` 明确选择当前相册第一页中逗号分隔的测试文件名，用 `-e inspectProfile true` 将参数存入测试设备的应用缓存。
- `CameraLensFieldTest` 要求 X5 后镜头普通录像待机。临时切换拍照取景，再通过 APP 正常返回并读回模式。没有快门、删除或切换物理镜头的步骤。
- `CameraFieldTest` 可通过 `-e clip` 指定短视频进行远端静音播放检查。`CameraReplayTest` 仅离线读取已经缓存的参数及 `-e clips` 指定的本地测试文件。
- 真机测试之后重新构建和安装普通测试包即可恢复默认测试范围。

Field checks are opt-in. Choose one class and a known camera. The lens check requires an idle X5 in rear video mode and temporarily switches to photo preview. Verify restoration on the camera, particularly if the connection is interrupted. The other checks read settings and explicitly selected test media. No camera files are deleted.
