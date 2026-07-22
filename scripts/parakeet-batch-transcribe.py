#!/usr/bin/env python3
"""Transcribe a diagnostic WAV manifest with one loaded Parakeet model."""

from __future__ import annotations

import argparse
import json
from pathlib import Path


MODEL_ID = "mlx-community/parakeet-tdt-0.6b-v3"


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", type=Path)
    parser.add_argument("output", type=Path)
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    from mlx_audio.stt import load as load_model

    entries = json.loads(args.manifest.read_text(encoding="utf-8"))
    model = load_model(MODEL_ID)
    results = []
    for entry in entries:
        audio = Path(entry["audio"]).expanduser().resolve()
        generated = model.generate(str(audio), verbose=False)
        results.append(
            {
                "request_id": int(entry["request_id"]),
                "text": generated.text.strip(),
                "segments": [
                    {
                        "text": sentence.text.strip(),
                        "start": round(sentence.start, 3),
                        "end": round(sentence.end, 3),
                    }
                    for sentence in generated.sentences
                ],
            }
        )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(
        json.dumps({"model": MODEL_ID, "requests": results}, ensure_ascii=False, indent=2)
        + "\n",
        encoding="utf-8",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
