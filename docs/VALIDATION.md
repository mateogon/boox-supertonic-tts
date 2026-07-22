# Validation

Validation is reported in separate layers because one layer does not prove the
next.

## Deterministic source and build

- 99 JVM unit tests pass with zero failures, errors, or skipped tests.
- Android lint passes.
- Debug and AndroidTest APKs build with JDK 21 and Android SDK 34.
- Bootstrap verifies the pinned APK plus every required native library, model
  file, and embedded license by size and SHA-256.
- Script-level soak and diagnostic tool tests pass.

## Android and NeoReader

The engine has been installed with non-incremental ADB, registered as an Android
TTS service, exercised through Binder playback and file callbacks, and used in
NeoReader on an arm64 BOOX device. Technical testing covered:

- English and Spanish locale resolution;
- consecutive requests, cancellation, stop, and rebind behavior;
- mono 44.1 kHz PCM16 output and bounded callback chunks;
- estimated progress markers on playback and file-synthesis paths;
- a continuous 30-minute NeoReader session without runtime replacement or
  unbounded app-memory growth.

## Human reading status

Extended real reading is functional and subjectively close to the intended
experience. Small punctuation/pacing inconsistencies and occasional longer
generation waits remain. This is a community release candidate rather than a
claim of perfect speech or universal BOOX compatibility.

Device serials, captured book text, private diagnostic audio, and internal
handoffs are intentionally excluded from this public repository.
