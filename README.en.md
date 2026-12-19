# DiPlay-Legacy-ford

[简体中文](README.md)

A branch forked from [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android)
and [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay), fixing and validating compatibility
for Ford SYNC+ 1.0 head units.

Upstream baseline: `a6b57a17` (v0.4.19). Upstream rewrote its history, so this branch takes their current
`main` and replays our commits on top of it (first frame, cluster output, configurable and learned ports,
the kernel port table, decoder prewarm and warm pool, and the 109 that clears a stale route card).

## Features

Inherited from upstream:

- **CarPlay receiver**: wired USB and wireless (Wi-Fi Direct, the car's own hotspot, or the same LAN),
  with local MFi authentication. No jailbreak, dongle or external authentication server required.
- **Android interconnects**: Baidu CarLife+, Android Auto, ICCOA CarLink and Huawei HiCar receivers.
- **Head-unit integration**: BYD DiLink cluster and HUD output for navigation and media; Ford SYNC+ cluster
  turn guidance (broadcasts plus a localhost gateway, see below).
- **Legacy support**: Android 4.2 (API 17) and above, including armeabi-v7a and x86 32-bit platforms.
- **UI and audio**: follows the system language (Simplified and Traditional Chinese, English, Russian,
  Spanish and others); four independent volume sliders (0-150% in 5% steps, applied live), PCM gain
  ramping, an adjustable navigation duck ratio (20% by default) and a 48 kHz / 44.1 kHz media sample-rate
  choice (v0.4.11-0.4.18).
- **Display**: custom CarPlay safe-area pixel margins (2 px steps, 0-400 px); the theme can follow
  Amap Auto's day/night mode (v0.4.11-0.4.17).
- **Hotspot and Bluetooth**: hotspot without ADB on non-BYD Android 7.0-16 units; CSR8510 no longer blocks
  SSP pairing; shorter external Bluetooth SDP / pairing / HCI timeouts (v0.4.14-0.4.17).
- **Legacy units**: no more 4 KiB-page arm64 native crash, fewer concurrent class loads on Dalvik cold
  start, plus the touch-offset and rotary-knob fixes (v0.4.12-0.4.18).

The fixes added by this branch are described below.

## Fixes in this branch: video first-frame stability

**Symptom**: after connecting, the screen stays black. The codec either never starts or starts and
never outputs, and nothing touches it again — the only recovery was reconnecting.

**Fix**: the keyframe request and the decoder rebuild are now two independent paths.

- **Keyframe requests**: before the first frame renders, an IDR is requested every 1 s, 1.5 s and
  then 2 s. This path does not depend on frames arriving, does not consume the rebuild budget and
  does not require a live decoder, so both a still picture and a session whose configure failed are
  recovered.
- **Decoder rebuild**: still bounded to "frames arriving + 8 s without output + at most 3 attempts"
  so the screen cannot blank in a loop; a rebuild also requests a keyframe.
- **Duplicate configuration**: a new session that re-sends an identical SPS/PPS restarts the 8 s
  window instead of leaving the session without a deadline.
- **Picture refresh**: `RefreshPicture` no longer requires a live decoder.

Implementation: `shared/src/main/java/com/shilapi/xcertplay/media/FirstFrameWatchdog.kt`.
Unit tests: `FirstFrameWatchdogTest`, one case per situation above. Baseline write-up:
[docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md).

Three more pieces keep the 4 s create out of the first-frame path:

- **Prewarm**: the main-screen decoder starts creating as soon as the session renderer exists (create
  only, no configure), so the 4 s overlaps the handshake; a codec no config ever claims is released
  after two minutes instead of holding a VPU instance.
- **Warm pool**: a decoder that actually rendered is parked for two minutes when its worker exits and
  the next session with the same mime and size adopts it (setOutputSurface + flush + re-submit CSD).
- **Cooldown**: three failed configures put the decoder into a 12 s cooldown that only drops the chain
  and asks for a keyframe, instead of paying 4 s again for every arriving frame.

## Ford cluster output

The SYNC+ instrument does not read CarPlay. It accepts two exits only: broadcasts carrying Baidu's
navigation vocabulary, sent to the preinstalled instrument app, and a localhost gateway on port 9293
and its alternates that the factory instrument process dials by itself. One switch controls both:
**Navigation → Ford SYNC+ cluster → Cluster projection**, on by default.

- Guidance comes from `CarPlayGlance` (iAP2 route guidance); the icon table is `BaiduTurn`
- Built-in ports are 9293, 9394, 9410 and 54321-54326; **models differ**, so extra ports can be added
  in settings (for example `9294,54330`), and `describe()` reports `dialledPort=` when the port is unknown
- Before binding, the gateway reads `/proc/net/tcp`: ports another app holds (Baidu Maps, typically) are
  skipped and named in `describe()` as `heldBy=`; the primary port 9293 is reported on its own
- Baidu Maps usually holds 9293 first, so the gateway retries every 5 s; with no port bound the
  channel stays off and logs `no free navigation port`
- Unmapped Apple maneuver types are counted in `diplay_cluster_diag/unknown_types` for later mapping
- After a disconnect the gateway sends 109 (route finished) so the instrument returns to its compass
  screen instead of staying on "calculating route"; once per client per idle stretch

Details: [docs/FORD-CLUSTER-OUTPUT.md](docs/FORD-CLUSTER-OUTPUT.md).

## Requirements

- JDK 17 or later
- Android SDK, compileSdk 37
- NDK `25.2.9519653`
- Gradle 9.5 (the bundled wrapper is enough)

## Build

Fetch the libopus sources once before the first build:

```sh
python3 scripts/prepare-libopus.py
```

Then build the debug APK:

```sh
./gradlew :mobile:assembleDebug
```

The APK is written to `mobile/build/outputs/apk/debug/`.

| Item | Value |
| --- | --- |
| Application id | `com.shihab.diplay` |
| minSdk | 17 (Android 4.2) |
| Version | 0.4.19 (versionCode 177) |

## Install

The app is installed on the head unit, not on the iPhone. SYNC+ must allow third-party APKs; a debug
build is debug-signed.

## Signing

This repository provides no signing file that can be installed on SYNC+. Without the matching
signature, it may not install normally on SYNC+.

## License

- [xcertplay](https://github.com/shilapi/xcertplay): GPL-3.0.
- [DiPlay](https://github.com/shihabal3amri/DiPlay): upstream of this project.
- [DiAuto](https://github.com/shihabal3amri/DiAuto): UI interaction, AGPL-3.0.

Keep the notices in `docs/THIRD_PARTY_NOTICES.md` and `docs/licenses/` when redistributing a
modified build.
