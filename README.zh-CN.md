# DiPlay-Legacy-ford

[English](README.md) · 简体中文

基于 [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android) 与
[shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) 修改的私有分支，专门针对
**福特 SYNC+ 1.0 车机**做兼容修复。

## 原则

只做稳定性修复，不追"首帧更快"。动任何一条链路前先答两个问题：它解决的是哪一次实车故障？
它属于"催帧"这一侧（无损，可以重复），还是"重建"这一侧（有风险，默认不做）？

## 已落地的修复

### 视频首帧链路：催帧与重建解耦

首帧卡死不是"慢"，是永久黑屏：解码器没出画，之后也没有任何东西再去救它。本分支把两件事分开：

- **催帧（无损、可无限重复）**：首帧未出时按 1 秒 → 1.5 秒 → 2 秒的节奏持续请求 IDR，**不看帧流、不看重建预算、不看解码器是否存在**。静止画面（iPhone 不再推帧）与 configure 失败的会话都靠这一路救回。
- **重建（有风险）**：锁死"有帧 + 8 秒 + 3 次预算"，避免黑屏震荡；重建时强制请求一次关键帧。
- 新会话重发字节相同的 SPS/PPS 时会重新武装截止时间，而不是整场不武装；武装状态是显式布尔，不再用 `nanoTime > 0` 判断。
- "刷新画面"不再要求在解码器存在时才生效。

细节与纪律见 [docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md)，用例见
`shared/src/test/java/com/shilapi/xcertplay/media/FirstFrameWatchdogTest.kt`。

## 构建

- JDK 17+、Android SDK（compileSdk 37）、NDK `25.2.9519653`
- 首次构建前先拉固定版本的 libopus 源码：`python3 scripts/prepare-libopus.py`
- 构建：`./gradlew :mobile:assembleDebug`
- 应用 ID `com.shihab.diplay`，minSdk 17（Android 4.2+），当前版本 0.4.10（vc168）

## 安装

装在**车机**上，不是 iPhone。SYNC+ 需要允许安装第三方 APK；debug 包为 debug 签名。

## 签名

本仓不提供任何能在 SYNC+ 上安装的签名文件。没有对应的签名可能无法在 sync+ 上进行正常安装。

## 许可与致谢

- 基于 [xcertplay](https://github.com/shilapi/xcertplay)（GPL-3.0）与
  [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) 开发，界面交互衍生自
  [DiAuto](https://github.com/shihabal3amri/DiAuto)（AGPL-3.0）。
- 分发修改版本时保留 `docs/THIRD_PARTY_NOTICES.md` 与 `docs/licenses/`。
- CarPlay 为 Apple Inc. 的注册商标；本项目与 Apple、福特无隶属关系。
