# DiPlay-Legacy-ford

[English](README.en.md)

基于 [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android) 与
[shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) 的分支，针对福特 SYNC+ 1.0 车机做兼容性修复与验证。

上游基线：`a6b57a17`（v0.4.19）。上游改写过历史，本分支是把它最新的 `main` 取下来，再把这边的提交
重放上去（首帧链路、仪表投射、端口可配置 / 学习 / 读内核表、解码器预热与暖池、断开时给仪表补 109）。

## 功能

继承自上游的能力：

- **CarPlay 接收端**：有线 USB 与无线连接（Wi-Fi Direct、车机热点、同一局域网），本地完成 MFi 认证，无需越狱、加密狗或外部认证服务器。
- **Android 互联**：百度 CarLife+、Android Auto、ICCOA CarLink、华为 HiCar 接收模块。
- **车机集成**：比亚迪 DiLink 仪表与 HUD 导航/媒体信息输出；福特 SYNC+ 仪表转向投射（广播 + 本地 TCP 网关，见下）。
- **老车机兼容**：支持 Android 4.2（API 17）及以上，覆盖 armeabi-v7a、x86 等 32 位平台。
- **界面与音频**：跟随系统语言（简体、繁体中文、英文、俄文、西班牙文等）；四路独立音量（媒体 / 导航 / 通话 / Siri，0–150%，5% 步进，实时生效）、PCM 增益淡入淡出、导航压低音量可调（默认 20%）、媒体采样率可选 48 kHz / 44.1 kHz（v0.4.11–0.4.18）。
- **显示**：自定义 CarPlay 安全区像素边距（2 px 步进，0–400 px）；主题可跟随高德地图车机版昼夜模式（v0.4.11–0.4.17）。
- **热点与蓝牙**：非比亚迪 Android 7.0–16 车机免 ADB 自动开热点；CSR8510 不再屏蔽 SSP 配对；外置蓝牙 SDP / 配对 / HCI 超时缩短（v0.4.14–0.4.17）。
- **老车机**：4 KiB 页 arm64 原生库不再闪退；Dalvik 冷启动减少并发加载；触控偏移、旋钮误判黑框已修（v0.4.12–0.4.18）。

本分支新增的修复见下一节。

## 本分支的修复：视频首帧稳定性

**问题**：车机连上后画面一直黑屏。解码器没有启动，或启动后没有输出帧，此后没有机制再次介入，只能重连。

**修复**：将"请求关键帧"与"重建解码器"拆为两条独立路径。

- **关键帧请求**：首帧渲染前，按 1 秒、1.5 秒、2 秒的自适应间隔持续向 iPhone 请求 IDR。该校验不依赖帧到达、不消耗重建预算、不要求解码器已就绪，因此静止画面与 configure 失败的会话都能被恢复。
- **解码器重建**：仍然限制为"有帧到达 + 8 秒无输出 + 最多 3 次"，避免反复黑屏；重建时同步请求关键帧。
- **重复配置**：新会话重发内容相同的 SPS/PPS 时，重新计时 8 秒窗口，不再出现整场会话不设超时的情况。
- **画面刷新**：`RefreshPicture` 不再要求解码器存在。

另外三件事解决"4 秒建码挡在首帧前面"：

- **预热**：会话渲染器建好后就让主屏解码器开始 create（只 create，不 configure），4 秒与握手重叠；两分钟等不到 config 就释放，不占着 VPU。
- **暖池**：真正渲染过画面的解码器在线程退出时停 2 分钟，下一次同规格连接直接接管（setOutputSurface + flush + 重喂 CSD，零建码）。
- **冷却**：configure 连续失败 3 次进 12 秒冷却，期间只丢链 + 催关键帧，不再每帧重试 4 秒。

实现位于 `shared/src/main/java/com/shilapi/xcertplay/media/FirstFrameWatchdog.kt`、`VideoDecoder.kt`、`VideoDecoderWarmPool.kt`，
单元测试 `FirstFrameWatchdogTest` 覆盖每种情形，基线说明见
[docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md)。

## 福特仪表投射

SYNC+ 的仪表不读 CarPlay，只认两条出口：向预装仪表应用发百度导航词汇的广播，以及在本机 9293 等端口
起一个网关，让原厂仪表进程自己连进来。两条出口同一份数据，由设置里的一个开关控制：
**导航 → 福特 SYNC+ 仪表 → 仪表投射**，默认开启。

- 数据源是 `CarPlayGlance`（iAP2 路线指引），转向码表在 `BaiduTurn`
- 内置端口 9293、9394、9410、54321–54326；**不同车型连的端口不同**，设置里可追加（例如 `9294,54330`），不知道端口号就看 `describe()` 里的 `dialledPort=`
- 绑定前先读 `/proc/net/tcp`：别人（比如百度地图）占着的口直接跳过并在 `describe()` 的 `heldBy=` 里写明包名；主口 9293 单独列出
- 地图应用常先占 9293，网关每 5 秒重试补绑；一个端口都绑不上就整条不通，日志是 `no free navigation port`
- 没映射过的苹果转向类型记进 `diplay_cluster_diag/unknown_types`，供后续补表
- 断开连接后给仪表补发一条 109（路线结束），仪表回到默认指南针界面，不再停在「路线计算中」；每条连接每段空闲只发一次

细节见 [docs/FORD-CLUSTER-OUTPUT.md](docs/FORD-CLUSTER-OUTPUT.md)。

## 环境要求

- JDK 17 或以上
- Android SDK，compileSdk 37
- NDK `25.2.9519653`
- Gradle 9.5（使用仓库内 wrapper 即可）

## 构建

首次构建前需要准备 libopus 源码：

```sh
python3 scripts/prepare-libopus.py
```

然后构建 debug 包：

```sh
./gradlew :mobile:assembleDebug
```

产物位于 `mobile/build/outputs/apk/debug/`。

| 项目 | 值 |
| --- | --- |
| 应用 ID | `com.shihab.diplay` |
| minSdk | 17（Android 4.2） |
| 版本 | 0.4.19（versionCode 177） |

## 安装

应用安装在车机上，不是 iPhone。SYNC+ 需要在系统中允许安装第三方 APK；debug 包为 debug 签名。

## 签名

本仓不提供任何能在 SYNC+ 上安装的签名文件。没有对应的签名可能无法在 sync+ 上进行正常安装。

## 许可

- [xcertplay](https://github.com/shilapi/xcertplay)：GPL-3.0。
- [DiPlay](https://github.com/shihabal3amri/DiPlay)：本项目上游。
- [DiAuto](https://github.com/shihabal3amri/DiAuto)：界面交互来源，AGPL-3.0。

修改后再分发时，请保留 `docs/THIRD_PARTY_NOTICES.md` 与 `docs/licenses/` 中的声明。
