<div align="center">

<img src="./app/src/main/res/drawable-nodpi/bap.png" alt="Bap Icon" width="120" height="120" />

# Bap

**极简、免登录的纯原生 Android Bilibili 音频播放器**

[![Latest Release](https://img.shields.io/github/v/release/R1tain/Bap?style=flat-square&label=Download%20APK&color=fe738f)](https://github.com/R1tain/Bap/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(arm64--v8a)-3ddc84?style=flat-square&logo=android&logoColor=white)](https://github.com/R1tain/Bap/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%2B%20Media3-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#技术栈)
[![License](https://img.shields.io/badge/License-MIT-lightgrey?style=flat-square)](./LICENSE)

</div>

---

## 为什么做 Bap？

如果你只想在手机上安静地听 B 站的音乐、播客、有声书、讲故事或课程，而不需要视频画面、弹幕、评论、推荐流、歌词或账号登录，**Bap** 就是为此而生的极简工具：

- **纯原生轻量**：100% Kotlin + Jetpack Compose + Media3 ExoPlayer 编写，无跨平台引擎冗余，安装包仅 **~2.4 MB**，低内存、低功耗。
- **完全免登录**：不要求登录 B 站账号，不收集任何用户隐私数据，本地所有歌单、进度与搜索历史均存储在设备本地 SQLite 中。
- **专注听音频**：针对长音频熄屏后台播放、WiFi/蜂窝切网、弱网断流与多 P/合集连播做了深度优化。

---

## 核心功能

### 1. 免登录搜索 & 全格式链接解析
- 支持关键词搜索、**搜索历史**（点击复搜、单条删除、一键清空）以及搜索页**一键粘贴链接并查询**。
- 支持从 B 站 App 直接通过系统 **「分享 → Bap」** 唤起解析。
- 完整支持主流与国际版/Play 版链接格式：
  - `b23.tv`、`bili2233.cn`、`bili.im` 短链自动追踪解析
  - `bilibili.com`、`bilibili.tv`、`biliintl.com` 长链
  - `BV` 号、`av` 号、多 P 视频选集、UP 主公开合集与系列连播
- 支持多 P 与合集**一键「全部加队列」/「全部加歌单」**。

### 2. 稳定的后台播放与网络自愈
- **IPv4 优先 DNS**：规避部分宽带 WiFi 环境下 IPv6 异常导致的起播卡顿。
- **智能 CDN 调度**：优先选择 `upos` 主干节点，自动降权不稳定镜像与非标端口；遇 403/断流自动切源并重新解析。
- **切网自动恢复**：WiFi 与移动网络切换时自动清理旧连接池并无缝续播，支持硬件音频 Offload 降低熄屏功耗。
- **精准断点续播**：持久化当前队列、播放位置、倍速与音质，杀进程重启后精准恢复。

### 3. 防漂移定时关闭
- 支持 `15 / 30 / 45 / 60` 分钟、自定义 `1–1440` 分钟，以及**播完当前内容后暂停**。
- 基于系统 `elapsedRealtime` + `AlarmManager` 定时校准，熄屏深度休眠不漂移。

### 4. 离线缓存 & 歌单管理
- **两级缓存**：自动边播边缓存（支持一键清理）+ 单曲/整歌单离线缓存（支持暂停、HTTP 206 断点续传、离线播放与 `.m4a` 导出）。
- **本地歌单与备份**：自定义歌单排序、整单缓存，右上角菜单支持 **JSON 备份与无损合并恢复**（`Bap-playlists.json`），换机不丢歌单。
- **队列与播放历史**：队列页支持「待播队列 / 最近播放」切换、播放模式选择与一键清空队列。

---

## 下载与安装

1. 前往 [**Releases 页面**](https://github.com/R1tain/Bap/releases/latest) 下载最新的 `Bap-v*-arm64-v8a.apk`。
2. 支持 **Android 8.0+** 及 **HarmonyOS 4** 的 `arm64-v8a` 设备直接安装。
3. 本仓库使用固定签名密钥构建 Release，后续发布新版本可直接覆盖升级，保留全部本地歌单、搜索历史、播放进度与离线缓存。

---

## 技术栈

- **语言与界面**：Kotlin 2.0、Jetpack Compose、Material 3（纯黑 OLED 深色主题）
- **音频引擎**：AndroidX Media3（ExoPlayer + MediaSession + OkHttp DataSource）
- **网络与存储**：OkHttp 4、Kotlin Coroutines、原生 SQLite

## 本地构建

需要 JDK 17 与 Android SDK（API 35）：

```bash
# 运行单元测试
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug

# 构建 Release APK
./gradlew :app:assembleRelease
```

---

## 免责声明与许可

- 本项目基于 [MIT License](./LICENSE) 开源。
- Bap 为第三方开源音频播放客户端，**不托管、不存储、不分发任何音视频内容**，所有媒体数据均由用户设备直接从 Bilibili 公开接口获取，请遵守相关平台服务条款与版权法规。
