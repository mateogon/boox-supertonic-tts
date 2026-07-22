# BOOX device setup

## Safety rules

- Use `adb install --no-incremental -r`. Incremental install has caused package
  loss on tested BOOX firmware.
- Keep a known-working APK before upgrading.
- Do not change the Android default TTS engine unless you intend to.
- Never publish device serials or captured reading text in bug reports.

## Connect

Enable Developer options and USB debugging, connect and unlock the BOOX device,
then accept the host authorization prompt.

```bash
adb devices -l
```

The device state must be `device`, not `unauthorized` or `offline`. If more than
one device is connected, pass a serial explicitly with `adb -s SERIAL` or set
`ADB_SERIAL` for the project scripts.

## Preserve rollback

Before installing an update, locate and pull the currently installed package:

```bash
mkdir -p build/device-rollback
installed_path="$(adb shell pm path dev.learningledger.readingtts | sed 's/^package://')"
adb pull "$installed_path" build/device-rollback/boox-supertonic-tts-previous.apk
sha256sum build/device-rollback/boox-supertonic-tts-previous.apk
```

## Install and verify

```bash
adb install --no-incremental -r boox-supertonic-tts-debug.apk
adb shell settings get secure tts_default_synth
```

Open **BOOX Supertonic TTS**, choose a language, and save. Restart an existing
NeoReader TTS session to force a fresh engine binding.

Useful read-only checks are also available:

```bash
scripts/validate-device.sh --expect-default any
scripts/diagnose-adb.sh
```

## Roll back

If the new build regresses, reinstall the preserved APK with the same safe
installer mode:

```bash
adb install --no-incremental -r build/device-rollback/boox-supertonic-tts-previous.apk
```

Android requires the same signing key to update an installed package. Debug
builds from different machines may therefore require uninstalling first; doing
so deletes app settings, so preserve the working APK and settings evidence
before making that choice.
