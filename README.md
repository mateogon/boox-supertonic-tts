# BOOX Supertonic TTS

An unofficial, offline Android text-to-speech engine for BOOX NeoReader,
powered by [Supertonic 3](https://github.com/supertone-inc/supertonic) and
[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

BOOX Supertonic TTS runs fully on the device, exposes a normal Android TTS
service, and can be selected directly inside NeoReader. It currently provides
first-class English and Spanish settings, configurable speed and punctuation
pauses, estimated word-progress callbacks, cancellation, and bounded local
diagnostics.

> [!IMPORTANT]
> This is an independent community project. It is not affiliated with,
> endorsed by, or supported by ONYX/BOOX, Supertone, k2-fsa, or Microsoft.

## Why this exists

NeoReader can use third-party Android TTS engines, but many available engines
depend on cloud services, sound unnatural, or behave poorly during long reading
sessions. This project packages the compact Supertonic 3 model as a reproducible
arm64 Android engine and adapts its delivery behavior for BOOX reading.

## Features

- Fully offline synthesis after installation.
- English and Spanish language selection in the app settings.
- Optional “follow requested language” mode for all 31 languages exposed by
  the pinned Supertonic model.
- Persistent voice, speed, final-pause, and diagnostic settings.
- One model instance and serialized inference to avoid native concurrency bugs.
- Cooperative cancellation and safe Android TTS terminal handling.
- Estimated `rangeStart` progress callbacks for NeoReader highlighting.
- Reproducible bootstrap from a pinned upstream APK with per-file SHA-256
  verification.
- No model weights, native binaries, signing keys, or device data committed to
  Git.
- An independent display-uniformity test APK for separating panel, refresh,
  grayscale, and highlight-compositing artifacts.

## Status

The engine is usable for normal reading and has completed unit, build,
instrumentation, and extended NeoReader testing on an arm64 BOOX device. Human
reading tests are positive, with occasional small pacing inconsistencies around
punctuation still possible. See [Known limitations](docs/KNOWN_LIMITATIONS.md)
and [Validation](docs/VALIDATION.md).

## Install on BOOX

1. Download `boox-supertonic-tts-debug.apk` from the
   [latest release](https://github.com/mateogon/boox-supertonic-tts/releases/latest).
2. Enable Developer options and USB debugging on the BOOX device.
3. Connect exactly one authorized device and verify it:

   ```bash
   adb devices -l
   ```

4. Install without Android incremental install:

   ```bash
   adb install --no-incremental -r boox-supertonic-tts-debug.apk
   ```

5. Open **BOOX Supertonic TTS**, choose **English**, **Spanish**, or
   **Follow requested language**, and tap **Save**.
6. In NeoReader, select **BOOX Supertonic TTS** as the text-to-speech engine.
   If NeoReader already had a TTS session open, close and reopen it so Android
   creates a fresh engine binding.

The package ID remains `dev.learningledger.readingtts` so this public build can
update earlier Reading TTS test builds signed with the same debug key. Always
preserve a working APK before replacing an installation.

Detailed device and rollback guidance: [Device setup](docs/DEVICE_SETUP.md).

## Build from source

Requirements:

- macOS or Linux, or a POSIX shell on Windows;
- JDK 21 recommended;
- Android SDK 34;
- `curl`, `unzip`, and standard POSIX tools.

```bash
git clone https://github.com/mateogon/boox-supertonic-tts.git
cd boox-supertonic-tts
scripts/bootstrap.sh --download
./gradlew testDebugUnitTest
./gradlew lintDebug assembleDebug
```

The bootstrap downloads a pinned public sherpa-onnx APK, verifies its size and
SHA-256, then extracts only the required arm64 libraries and Supertonic assets
under the gitignored `vendor-cache/` directory. Downloads are never implicit.

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Device setup and rollback](docs/DEVICE_SETUP.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)
- [Validation](docs/VALIDATION.md)
- [Display uniformity test](docs/DISPLAY_UNIFORMITY_TEST.md)
- [Third-party software and model notices](THIRD_PARTY_LICENSES.md)
- [Contributing](CONTRIBUTING.md)

## Privacy

Standard diagnostics record request IDs, character counts, locale, stage,
sample rate, and timings—not full text. A separate five-minute deep capture can
be enabled explicitly from the app; it stores text and PCM locally in the app’s
private external directory for debugging. Do not enable deep capture while
reading sensitive material.

## License

Project code is licensed under the [Apache License 2.0](LICENSE). sherpa-onnx,
ONNX Runtime, and Supertonic retain their respective licenses and notices; see
[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
