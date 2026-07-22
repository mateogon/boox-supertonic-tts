# Architecture

## Boundary

BOOX Supertonic TTS is an Android `TextToSpeechService`. NeoReader owns book
access, request boundaries, ordering, and playback UI. The engine synthesizes
only the text Android sends; it does not read books or patch NeoReader.

## Request flow

```text
NeoReader / Android SynthesisRequest
  -> ReadingTtsService
  -> immutable SettingsSnapshot
  -> RequestLanguageResolver + ReadingTextNormalizer
  -> SynthesisPipeline
  -> one serialized SherpaRuntime / Supertonic model
  -> StreamingTailTrimmer
  -> estimated SpeechRangePlanner markers
  -> mono PCM16 SynthesisCallback
```

Each request reads settings once. English or Spanish selection overrides the
locale sent by NeoReader; follow-request mode normalizes supported Android and
ISO language aliases. No text-based language detection is performed.

## Runtime invariants

- Exactly one `OfflineTts` model instance.
- Model loading and inference are serialized.
- One native inference per Android request.
- Cancellation is cooperative; no second inference starts after cancellation.
- Android receives one terminal outcome per request.
- PCM is finite, clamped, mono, signed 16-bit, and emitted in bounded chunks.
- Final-silence trimming never removes internal pauses or voiced samples.

The pinned sherpa-onnx Supertonic callback currently becomes available after a
whole request has been generated. Kotlin briefly buffers the trimmed callback
output so progress ranges can be scheduled before playback begins. This reduces
callback overhead but does not make native inference truly incremental.

## Progress markers

Supertonic does not expose word-level alignment. `SpeechRangePlanner` therefore
maps original UTF-16 word ranges monotonically across emitted speech frames,
excluding the configured final tail. These markers improve NeoReader progress
behavior but are estimates, not phoneme timestamps.

## Model provenance

The project pins sherpa-onnx `v1.13.4` at commit
`142807252687d81b40d6315f23470a1512a00de3`. `scripts/bootstrap.sh` downloads a
known public Android engine artifact and independently verifies the source APK,
two arm64 native libraries, the Supertonic model files, and embedded model
license before creating `vendor-cache/bootstrap/`.
