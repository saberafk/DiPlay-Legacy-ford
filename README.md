# DiPlay-Legacy-ford

English · [简体中文](README.zh-CN.md)

A private branch modified from [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android)
and [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay), fixing compatibility for
**Ford SYNC+ 1.0 head units**.

## Rules

Stability fixes only; a faster first frame is not a goal. Before touching any path, answer two
questions: which real failure on the car does this fix, and does it sit on the "request a keyframe"
side (lossless, repeatable) or the "rebuild the codec" side (risky, off by default)?

## What is fixed so far

### Video first frame: rescue decoupled from rebuild

A stalled first frame is not slow, it is a permanent black screen: the codec never renders and
nothing rescues it afterwards. This branch separates the two concerns:

- **Rescue (lossless, repeatable):** while no first frame has rendered, an IDR is re-requested on a
  1 s → 1.5 s → 2 s cadence. It ignores the frame flow, the rebuild budget and whether a decoder
  exists, so a still picture (the iPhone stops pushing video) and a session whose codec never
  configured are both rescued.
- **Rebuild (risky):** still locked to "frames arriving + 8 s + 3 attempts", and accompanied by a
  forced keyframe, so a stream nothing can fix does not blank the screen in a loop.
- A byte-identical SPS/PPS re-sent by a new session re-arms the deadline instead of leaving it
  disarmed for the whole session; the armed state is an explicit flag rather than a
  `nanoTime > 0` comparison.
- A picture refresh no longer requires a live decoder to do anything.

The reasoning and the discipline are in [docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md);
the cases are in `shared/src/test/java/com/shilapi/xcertplay/media/FirstFrameWatchdogTest.kt`.

## Build

- JDK 17+, Android SDK (compileSdk 37), NDK `25.2.9519653`
- Fetch the pinned libopus sources once: `python3 scripts/prepare-libopus.py`
- Build: `./gradlew :mobile:assembleDebug`
- Application id `com.shihab.diplay`, minSdk 17 (Android 4.2+), currently 0.4.10 (vc168)

## Install

Install on the **car**, not the iPhone. SYNC+ must allow third-party APKs; a debug build is
debug-signed.

## Signing

This repository provides no signing file that can be installed on SYNC+. Without the matching signature, a build may not install normally on SYNC+.

## License and credits

- Built on [xcertplay](https://github.com/shilapi/xcertplay) (GPL-3.0) and
  [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay); the UI interaction derives from
  [DiAuto](https://github.com/shihabal3amri/DiAuto) (AGPL-3.0).
- Keep `docs/THIRD_PARTY_NOTICES.md` and `docs/licenses/` when distributing a modified build.
- CarPlay is a trademark of Apple Inc.; this project is not affiliated with Apple or Ford.
