# Known limitations

## Native generation is request-buffered

With the pinned sherpa-onnx `v1.13.4` integration, the Supertonic callback is
delivered after a complete request has been synthesized. Longer NeoReader
requests can therefore take longer before playback starts. The engine avoids
splitting them again because synthetic boundaries can restart prosody or lose
context.

## Punctuation pacing is not perfectly uniform

Final comma, period, question, and fallback pauses are configurable and
deterministic at the engine boundary, but NeoReader request boundaries and model
prosody can still produce occasional pacing inconsistencies.

## NeoReader owns request boundaries

NeoReader may split text at awkward positions, including inside a word. The
engine cannot wait for an unknown future request without delaying completion or
risk losing speech when reading is paused or stopped.

## Progress is estimated

Highlight ranges are distributed over generated speech frames. They are useful
for visible progress but are not measured word/audio alignment.

## Cancellation is cooperative

`onStop()` prevents later delivery and prevents a new inference from being
started, but a native inference already inside Supertonic may finish before its
result can be discarded.

## Platform scope

- arm64-v8a only;
- Android min SDK 21, compile/target SDK 34;
- tested primarily on BOOX NeoReader;
- release APKs are currently debug-signed community builds, not Play Store
  releases.
