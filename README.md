# DiPlay-Legacy-ford

[English](README.en.md)

从 [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android) 和
[shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) 改出来的分支，目标车机是福特 SYNC+ 1.0。

自己用的分支：改动只在这里，没往原作者仓库提 PR。

## 改了什么

**视频首帧卡死。** 现象是连上以后一直黑屏。不是慢，是不出画：解码器没起来，或者起来了不出帧，
之后也没有任何东西再去管它。

做法是把两件事拆开：

- **一直要关键帧。** 首帧没出来就按 1 秒、1.5 秒、2 秒的间隔反复向 iPhone 要 IDR，不管有没有
  帧进来，不管解码器在不在。iPhone 不推流（静止画面）和 configure 失败的会话，靠这一条救回来。
- **重建解码器还是加锁。** 帧在进、8 秒没出画、最多重建 3 次。避免画面反复黑。
- 新会话重发同一份 SPS/PPS 时，现在会重新计算这个 8 秒。以前是一短路整场都不管了。
- `RefreshPicture` 不再要求解码器存在才干活。

一句经验：别把"首帧更快"当目标。更早、更频繁地重建试过，实车更差。

细节在 [docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md)，用例在
`shared/src/test/java/com/shilapi/xcertplay/media/FirstFrameWatchdogTest.kt`。

## 编译

要 JDK 17+、Android SDK（compileSdk 37）、NDK `25.2.9519653`。

```sh
python3 scripts/prepare-libopus.py    # 拉 libopus 源码，跑一次就够
./gradlew :mobile:assembleDebug
```

产物在 `mobile/build/outputs/apk/debug/`。包名 `com.shihab.diplay`，minSdk 17，当前版本 0.4.10（vc168）。

## 装车机

装在车机上，不是 iPhone。SYNC+ 得允许装第三方 APK；debug 包就是 debug 签名。

## 签名

本仓不提供任何能在 SYNC+ 上安装的签名文件。没有对应的签名可能无法在 sync+ 上进行正常安装。

## 许可

xcertplay 是 GPL-3.0，DiPlay 的界面来自 DiAuto（AGPL-3.0）。改了再分发的话，
`docs/THIRD_PARTY_NOTICES.md` 和 `docs/licenses/` 别删。
