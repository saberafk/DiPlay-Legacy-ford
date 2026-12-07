# DiPlay-Legacy-ford

[简体中文](README.md)

A branch forked from [chery-coder/DiPlay-Legacy-Android](https://github.com/chery-coder/DiPlay-Legacy-Android)
and [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay), aimed at Ford SYNC+ 1.0 head units.

Personal branch: changes stay here, no PRs to the original repositories.

## What changed

**Video dead on first frame.** You connect, and the screen stays black. It is not slow decoding: the
codec either never starts or never outputs, and after that nothing touches it again.

The fix splits that into two separate things:

- **Keep asking for a keyframe.** While no first frame has shown, ask the iPhone for an IDR every
  1 s, 1.5 s, then 2 s. It does not care whether frames are arriving, or whether a decoder exists.
  A still picture (the iPhone stopped pushing) and a session whose configure failed are both
  recovered by this alone.
- **Rebuilding the decoder stays gated.** Frames arriving, 8 s with nothing on screen, at most 3
  rebuilds. Otherwise the screen keeps blanking.
- A new session that re-sends the same SPS/PPS now restarts that 8 s window. It used to short-circuit
  and leave the session unattended.
- `RefreshPicture` no longer requires a live decoder to do anything.

One thing learned the hard way: do not chase a faster first frame. Earlier and more frequent rebuilds
were tried, and they were worse on the car.

Details: [docs/FIRST-FRAME-BASELINE.md](docs/FIRST-FRAME-BASELINE.md). Tests:
`shared/src/test/java/com/shilapi/xcertplay/media/FirstFrameWatchdogTest.kt`.

## Build

Needs JDK 17+, Android SDK (compileSdk 37) and NDK `25.2.9519653`.

```sh
python3 scripts/prepare-libopus.py    # fetches the libopus sources, once
./gradlew :mobile:assembleDebug
```

The APK lands in `mobile/build/outputs/apk/debug/`. Application id `com.shihab.diplay`, minSdk 17,
currently 0.4.10 (vc168).

## Install

On the car, not the iPhone. SYNC+ has to allow third-party APKs; a debug build is debug-signed.

## Signing

This repository provides no signing file that can be installed on SYNC+. Without the matching
signature, it may not install normally on SYNC+.

## License

xcertplay is GPL-3.0; the DiPlay UI comes from DiAuto (AGPL-3.0). If you redistribute a modified
build, keep `docs/THIRD_PARTY_NOTICES.md` and `docs/licenses/`.
