# First-frame baseline: four dead spots, rescue decoupled from rebuild

Source: the field note 《有线首帧卡死链路与四个死角》 (2026-11-07). This file records what the
baseline is, so a later "make it faster" idea is measured against it rather than replacing it.

## What the baseline is

A wired session decodes its first frame in about 4 s. When it stalls it stalls forever: a black
screen that no later frame ever replaces. The configuration below is **stable on the car**; its
price is a long black screen (up to 30 s cold, 17 s warm). Every attempt to shorten that time -
earlier or more frequent rebuilds, more configure retries, a cleverer warm pool - was **worse on
the car**, so the first-frame path is no longer a place to optimise for speed.

     SPS/PPS + IDR -> codec build (~4 s) -> queue fills -> flush drops the parameter sets
                   -> first frame renders  -> still picture (the iPhone stops pushing frames)

## The four dead spots

Each one silenced the watchdog by itself; a session could hit all four at once.

1. **A gate that reads "no frames" as "leave the codec alone".** A still picture is exactly a
   stream with no frames, so the one case the rescue exists for never reached it. In this tree the
   rescue is gated on `referenceChain.needsKeyFrame`, which only fires once the chain is broken.
2. **A re-sent, byte-identical SPS/PPS.** A new session re-sending the same config short-circuits
   `configureDecoder()`, so the decoder is never rebuilt **and nothing re-arms the deadline**: the
   whole session runs without a watchdog.
3. **`nanoTime == 0`.** Deriving "armed" from `armedAtNanos > 0` disarms the watchdog on a codec
   that became ready near nanoTime zero, because 0 is a legal timestamp.
4. **Waiting only for an IDR, then running out of budget.** Once a re-feed of SPS/PPS failed there
   was nothing left to do; after the third rebuild the stream lay down for good, and a "refresh
   picture" path that still guarded on a live decoder did nothing at all.

## The fix: lossless rescue and risky rebuild, decoupled

`FirstFrameWatchdog` keeps the two apart, because only one is safe to repeat.

- **Rescue (lossless, repeatable):** ask the iPhone for a fresh IDR every 1 s while the codec is
  fresh, then every 1.5 s inside the first 20 s, then every 2 s. It ignores the frame flow, the
  rebuild budget and whether a decoder exists. A still picture, or a codec that failed to
  configure, is rescued by this path alone. The back-off exists because every answer is a full
  frame: piling those into an input queue that is already struggling ends in a full discard.
- **Rebuild (risky):** still locked to *frames arriving + 8 s + 3 attempts*. The timeout covers a
  slow create/configure/start (~4 s on an i.MX8) plus margin; the budget keeps a stream nothing can
  fix from oscillating; the frame gate keeps a still picture from blanking the screen.

A fresh codec, a re-sent config and a new session clear the budget and re-arm. The first rendered
frame stops the rescue. Arm state is an explicit boolean, never a timestamp comparison.

## How it sits next to the existing recovery paths

- **Keyframe-wait gate (issue #251):** that gate stops a rebuild from racing an in-flight keyframe
  wait. The rescue deliberately ignores it - it sends no rebuild - and the rebuild side is a
  separate, bounded decision.
- **Stall rebuilds (issue #346, `DecoderStallRebuildTracker`):** that path needs 30 queued frames
  without output, i.e. it needs input to notice a stall. The first-frame deadline needs only time,
  so a decoder that never renders while a still picture keeps the queue empty is still covered.
- **Reverse cold start (issue #315):** while the video is suspended for reverse the decoder is
  intentionally gone, so both the rescue and the deadline stay inside the `!reverseSuspended`
  guard; the resume path owns the restart.
- **A hard reset reuses `recover(forceRebuild = true)`:** release, drop the chain, force a
  keyframe - `feed()` rebuilds on the next acceptable frame. There is no second rebuild path.

## Where it lives

- `shared/src/main/java/com/shilapi/xcertplay/media/FirstFrameWatchdog.kt`
  `shouldRequestKeyFrame` (unconditional rescue), `shouldHardReset` (frames arriving && decoder
  ready && surface visible && 8 s), the 3-attempt budget, and the 1 s / 1.5 s / 2 s cadence with its
  8 s and 20 s windows.
- `shared/src/main/java/com/shilapi/xcertplay/media/AndroidMediaSink.kt`, `VideoDecoder`: the
  worker loop calls `maybeFirstFrameWatchdog()` and the rescue each iteration;
  `configureDecoder` arms on a fresh codec and re-arms on the short-circuit; the first rendered
  frame calls `onFirstFrameRendered`; `releaseDecoder` disarms the rebuild side only.
- `shared/src/test/java/com/shilapi/xcertplay/media/FirstFrameWatchdogTest.kt` holds one case per
  dead spot: the 8 s deadline armed at nanoTime 0, the still picture, the re-sent config, and the
  rescue outliving both the budget and the decoder.

## Decoder startup: prewarm, warm pool, cooldown

The 4 s create is not something the rescue can shorten; it has to be moved out of the way or paid
again on every reconnect. Three pieces from the CarMoreNext build do that, and this branch now has
them:

- **Prewarm.** `CarPlayHostActivity` asks the sink for the likely codec right after the session's
  renderer is built; the worker only runs `createDecoder`, so the hardware create overlaps the
  Wi-Fi/USB handshake instead of sitting in front of the first frame. A codec nobody configures is
  released after two minutes (`PREWARM_TTL_MILLIS`), because it is holding a VPU instance.
- **Warm pool.** A decoder that actually rendered a frame is parked for up to two minutes and
  adopted by the next session with the same mime and size: `setOutputSurface` + `flush` +
  re-submit CSD, no create and no configure. A wedged codec (`recover(forceRebuild = true)`) and a
  codec whose surface died are never parked.
- **Configure cooldown.** One configure costs about 4 s here. Three consecutive failures put the
  decoder into a 12 s cooldown that only drops the chain and asks for a keyframe, instead of paying
  4 s for every arriving frame.

Earlier builds of this fork did the opposite: every recovery rebuilt the codec, and a failing
configure was retried per frame. On this hardware that is a continuously black screen, which is what
the cooldown exists to stop.

## Discipline

- Do not treat "a faster first frame" as a goal. Earlier or more frequent **rebuilds** were measured
  on the car and were worse. Prewarm, the warm pool and the configure cooldown are a different
  thing: they do not rebuild anything, they stop the 4 s create from sitting in the critical path
  and stop a failing configure from repeating.
- Prefer the stable change: one state path fewer, one duplicate flush fewer, no touching the codec
  while no frame arrives.
- Before evaluating any first-frame change, ask which side it is on: the rescue (lossless), the
  rebuild (risky), or the startup path (neither - moving the create, not repeating it). The rebuild
  side is off limits by default.
