# Third-party software and model notices

This repository does not commit the upstream APK, native libraries, or model
weights. `scripts/bootstrap.sh` obtains them from a pinned official artifact,
verifies them, and places them under gitignored `vendor-cache/`.

## sherpa-onnx

- Project: <https://github.com/k2-fsa/sherpa-onnx>
- Pinned source: tag `v1.13.4`, commit
  `142807252687d81b40d6315f23470a1512a00de3`
- License: Apache License 2.0
- License text at the pinned commit:
  <https://github.com/k2-fsa/sherpa-onnx/blob/142807252687d81b40d6315f23470a1512a00de3/LICENSE>

The Android engine source and `libsherpa-onnx-jni.so` are derived from this
project. Preserve its copyright notices, attribution, and Apache-2.0 license
when redistributing a built APK or source-derived code.

## ONNX Runtime

- Project: <https://github.com/microsoft/onnxruntime>
- License: MIT
- License text: <https://github.com/microsoft/onnxruntime/blob/main/LICENSE>

`libonnxruntime.so` is redistributed inside the pinned official Sherpa-ONNX
APK. Its exact binary is transitively pinned by both the APK hash and the
individual library hash; this project does not claim a separately verified
ONNX Runtime version.

## Supertonic 3

- Project: <https://github.com/supertone-inc/supertonic>
- Model source: <https://huggingface.co/Supertone/supertonic-3>
- License: MIT
- Copyright: 2025 Supertone Inc.

The pinned APK embeds the full MIT license at:

```text
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/LICENSE
```

The bootstrap preserves that file beside the generated model assets. Its
SHA-256 is
`0dfe0d0ba84416fe3879d9a34f4909d8d0137c78d1e95834177b0414ac096fa2`.
Include the license with any distribution containing the Supertonic software
or substantial portions of it.

## Release check

Before distributing an APK:

1. confirm the generated model `LICENSE` remains packaged;
2. include the sherpa-onnx Apache-2.0 license and required notices;
3. include the ONNX Runtime and Supertonic MIT notices;
4. re-audit licenses if any pinned artifact or upstream dependency changes.

This file records technical provenance and redistribution notices; it is not
legal advice.
