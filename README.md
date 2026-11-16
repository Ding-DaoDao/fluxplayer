<div align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="112" alt="Flux Player"/>
  <h1>Flux Player</h1>
  <p><strong>基于 AndroidX Media3 的 Material You 播放器 · 内置弹幕 · 网盘直连 · 听书</strong></p>
  <p>
    <code>v0.17.8</code> · <code>minSdk 24</code> · <code>GPL-3.0</code>
  </p>
  <p>
    <a href="#中文">简体中文</a> · <a href="#english">English</a>
  </p>
</div>

---

## 中文

**Flux Player** 是一款基于 **AndroidX Media3（ExoPlayer）** 与 **Jetpack Compose** 的 Android 播放器。它在 Material You 动态取色的界面里，把本地视频、网盘视频、多平台弹幕和听书整合到了一起。

### ✨ 功能特性

**播放**

- 🎨 **Material You** — 基于 Jetpack Compose + Material3，取色随壁纸变化
- 🎬 **格式覆盖** — Media3 内核，支持 HLS、DASH、RTSP 与本地媒体文件
- 🖼️ **画中画** — 小窗播放，边看边做别的事
- 🎧 **后台播放** — 熄屏或切后台继续听声音
- 📝 **字幕支持** — 外挂字幕加载，自动检测编码
- ⚙️ **手势与倍速** — 亮度/音量/进度手势、变速播放、进度记忆

**弹幕**

- 💬 **多平台弹幕** — Bilibili · 腾讯视频 · 爱奇艺 · 优酷 · 芒果TV · 弹弹Play
- 🚀 **高性能渲染** — 60fps 实时弹幕层，密度、透明度、速度、字体大小均可调
- 📁 **本地弹幕** — 支持指定本地弹幕目录

**网盘直连**

- ☁️ **主流网盘浏览与播放** — 阿里云盘 · 夸克网盘 · UC 网盘 · 天翼云盘 · 移动云盘（139）· 123 云盘 · 115 · 迅雷 · 光雅 · WebDAV · OpenList
- 🔍 **网盘搜索与缓存** — 目录内搜索、封面按需加载与本地缓存
- 🌐 **OpenList 内置服务** — 应用内启动本地媒体服务，方便投送到其他设备

**听书**

- 📚 **本地书库** — 扫描本地音频，按书名/章节组织，随时继续收听
- 🎙️ **在线有声书** — B 站听书、番茄听书等在线书源
- ☁️ **云端藏书** — 天翼云盘、移动云盘、123 云盘、夸克网盘、OpenList 直接作为书库
- 🧩 **书源引擎** — 基于规则（JDR）解析书源，可扩展

**其他**

- 💾 **备份与恢复** — 设置、书库与网盘凭证一键备份，支持自动定时备份
- 🌗 **深色模式** — 跟随系统或手动切换

### 📱 界面预览

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="220" alt="网盘浏览"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="220" alt="听书"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="220" alt="视频列表"/>
</p>

### 🏗 项目结构

```
:app               应用入口、导航与主题
:core:common       通用工具与扩展
:core:model        数据模型
:core:domain       领域层与用例
:core:data         数据层（仓库、网络客户端、网盘实现、备份）
:core:database     Room 持久化
:core:datastore    DataStore 偏好设置
:core:media        媒体处理与缩略图
:core:ui           通用 UI 组件与资源
:core:mcp          MCP 服务与工具接口
:core:tingshu      听书数据与书源
:core:jdr-engine   书源规则引擎
:feature:player    播放器与弹幕层
:feature:videopicker  本地/网盘文件浏览与选择
:feature:tingshu   听书
:feature:settings  设置
```

### 🛠 技术栈

| 分类 | 技术 |
|------|------|
| 语言 | Kotlin 2.3 |
| UI | Jetpack Compose + Material3 |
| 播放 | AndroidX Media3（ExoPlayer） |
| 依赖注入 | Hilt |
| 存储 | Room + DataStore |
| 网络 | OkHttp + Retrofit |
| 序列化 | Kotlinx Serialization |
| 弹幕 | DanmakuFlameMaster |
| 图片 | Coil |
| 构建 | Gradle 9.4（KTS + Version Catalog） |

### 📦 构建要求

- **JDK** 17+
- **Android SDK** compileSdk 37 / targetSdk 36 / minSdk 24
- **Gradle** 9.4.1（随 Wrapper 提供）
- 较新版本的 Android Studio（需支持 compileSdk 37 的 AGP）

### 🚀 快速开始

```bash
git clone https://github.com/Ding-DaoDao/fluxplayer.git
cd fluxplayer

# 构建 Debug 包
./gradlew assembleDebug

# 安装到已连接设备
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

也可以在 Android Studio 中直接打开工程、同步 Gradle 后运行。

### 🤝 致谢

Flux Player 的播放器基础来自 **[Next Player](https://github.com/anilbeesetti/nextplayer)**（作者 [Anil Beesetti](https://github.com/anilbeesetti)）。

多平台弹幕源的集成思路参考了 [海阔视界](https://github.com/qiusanshiye/HikerView) 的弹幕插件生态。

**主要第三方库：**

- [AndroidX Media3](https://github.com/androidx/media) — 媒体播放
- [DanmakuFlameMaster](https://github.com/bilibili/DanmakuFlameMaster) — 弹幕渲染
- [OkHttp](https://github.com/square/okhttp) — HTTP 客户端
- [Coil](https://github.com/coil-kt/coil) — 图片加载
- [Hilt](https://dagger.dev/hilt/) — 依赖注入
- [Room](https://developer.android.com/training/data-storage/room) — 本地数据库

### 📄 许可证

本项目基于 **GNU General Public License v3.0** 发布，完整条款见 [LICENSE](LICENSE)。

---

<details>
<summary><strong>English</strong>（点击展开 / click to expand）</summary>

## English

**Flux Player** is an Android media player built on **AndroidX Media3 (ExoPlayer)** and **Jetpack Compose**. It brings local videos, cloud-drive videos, multi-platform danmaku and audiobooks together in a Material You interface.

### ✨ Features

**Playback**

- 🎨 **Material You** — dynamic color theming on Jetpack Compose + Material3
- 🎬 **Format coverage** — HLS, DASH, RTSP and local media files via Media3
- 🖼️ **Picture-in-Picture** — keep watching while multitasking
- 🎧 **Background play** — audio keeps playing with the screen off
- 📝 **Subtitles** — external subtitle loading with encoding auto-detection
- ⚙️ **Gestures & speed** — brightness/volume/seek gestures, playback speed, resume position

**Danmaku**

- 💬 **Multi-platform sources** — Bilibili · Tencent Video · iQiyi · Youku · MangoTV · DandanPlay
- 🚀 **High-performance rendering** — 60fps overlay with adjustable density, opacity, speed and text size
- 📁 **Local danmaku** — load danmaku files from a custom directory

**Cloud drives**

- ☁️ **Browse and play** — Aliyun Drive · Quark · UC · 189 Cloud · 139 Cloud (China Mobile) · 123 Pan · 115 · Xunlei · GuangYa · WebDAV · OpenList
- 🔍 **Search & cache** — in-folder search, on-demand cover loading with local cache
- 🌐 **Built-in OpenList** — run a local media server inside the app

**Audiobooks**

- 📚 **Local library** — scan local audio and resume where you left off
- 🎙️ **Online sources** — Bilibili and Fanqie audiobooks
- ☁️ **Cloud libraries** — use 189 Cloud, 139 Cloud, 123 Pan, Quark or OpenList as a bookshelf
- 🧩 **Rule-based source engine** — JDR-driven, extensible

**Others**

- 💾 **Backup & restore** — settings, library and cloud credentials, with scheduled auto backup
- 🌗 **Dark mode** — follow system or switch manually

### 📱 Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="220" alt="Cloud drive browser"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="220" alt="Audiobooks"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="220" alt="Video library"/>
</p>

### 🏗 Project structure

```
:app                 App entry, navigation and theme
:core:common         Shared utilities and extensions
:core:model          Data models
:core:domain         Domain layer and use cases
:core:data           Repositories, network clients, cloud drives, backup
:core:database       Room persistence
:core:datastore      DataStore preferences
:core:media          Media processing and thumbnails
:core:ui             Shared UI components and resources
:core:mcp            MCP service and tool interfaces
:core:tingshu        Audiobook data and sources
:core:jdr-engine     Rule-based source engine
:feature:player      Player and danmaku overlay
:feature:videopicker Local / cloud file browser and picker
:feature:tingshu     Audiobooks
:feature:settings    Settings
```

### 🛠 Tech stack

| Category | Technology |
|----------|------------|
| Language | Kotlin 2.3 |
| UI | Jetpack Compose + Material3 |
| Player | AndroidX Media3 (ExoPlayer) |
| DI | Hilt |
| Storage | Room + DataStore |
| Network | OkHttp + Retrofit |
| Serialization | Kotlinx Serialization |
| Danmaku | DanmakuFlameMaster |
| Images | Coil |
| Build | Gradle 9.4 (KTS + Version Catalog) |

### 📦 Build requirements

- **JDK** 17+
- **Android SDK** compileSdk 37 / targetSdk 36 / minSdk 24
- **Gradle** 9.4.1 (bundled with the wrapper)
- A recent Android Studio that supports compileSdk 37

### 🚀 Getting started

```bash
git clone https://github.com/Ding-DaoDao/fluxplayer.git
cd fluxplayer

# Build a debug APK
./gradlew assembleDebug

# Install on a connected device
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

Or open the project in Android Studio, sync Gradle and run it on your device.

### 🤝 Credits

Flux Player is built upon **[Next Player](https://github.com/anilbeesetti/nextplayer)** by [Anil Beesetti](https://github.com/anilbeesetti).

The multi-platform danmaku integration is inspired by the danmaku plugin ecosystem of [Haikuo Vision](https://github.com/qiusanshiye/HikerView).

**Third-party libraries:**

- [AndroidX Media3](https://github.com/androidx/media) — media playback
- [DanmakuFlameMaster](https://github.com/bilibili/DanmakuFlameMaster) — danmaku rendering
- [OkHttp](https://github.com/square/okhttp) — HTTP client
- [Coil](https://github.com/coil-kt/coil) — image loading
- [Hilt](https://dagger.dev/hilt/) — dependency injection
- [Room](https://developer.android.com/training/data-storage/room) — local database

### 📄 License

Released under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for the full text.

</details>
