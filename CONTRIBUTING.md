# Contributing

Contributions are welcome, especially reproducible BOOX compatibility reports,
language validation, punctuation cases, and small correctness fixes.

## Before opening a change

1. Search existing issues.
2. Keep model/runtime ownership simple: one native model instance and serialized
   inference are deliberate safety contracts.
3. Do not add model weights, APKs, signing keys, device serials, captured book
   text, or diagnostic audio to Git.
4. Do not patch NeoReader or synthesize text it did not send through Android’s
   `TextToSpeechService` contract.

## Local validation

```bash
scripts/bootstrap.sh --download
./gradlew testDebugUnitTest --rerun-tasks
./gradlew lintDebug assembleDebug assembleDebugAndroidTest
scripts/tests/test-soak-tools.sh
scripts/tests/test-diagnostic-tools.sh
```

For device-facing changes, report source/tests, Android/Binder behavior, and
real NeoReader/audio observations separately. A green build is not evidence of
auditory quality.

By submitting a contribution, you agree that it is licensed under Apache-2.0.
