#!/usr/bin/env python3
"""Reconstruct a Reading TTS delivery timeline and optionally transcribe it once."""

from __future__ import annotations

import argparse
import csv
import json
import os
import re
import statistics
import subprocess
import sys
import wave
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class AudioDelivery:
    arrival_ns: int
    request_id: int
    segment: int
    wav_path: Path
    byte_offset: int
    byte_count: int


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("capture_dir", type=Path)
    parser.add_argument("--output-dir", type=Path)
    parser.add_argument("--skip-parakeet", action="store_true")
    parser.add_argument(
        "--parakeet-root",
        type=Path,
        default=os.environ.get("PARAKEET_TRANSCRIBE_ROOT"),
    )
    return parser.parse_args()


def read_key_value_tsv(path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    with path.open(encoding="utf-8") as handle:
        for row in csv.reader(handle, delimiter="\t"):
            if len(row) == 2:
                result[row[0]] = row[1]
    return result


def read_deliveries(request_dir: Path) -> tuple[list[AudioDelivery], str, int, int]:
    metadata = read_key_value_tsv(request_dir / "request.tsv")
    request_id = int(metadata["request_id"])
    sample_rate = int(metadata["sample_rate"])
    started_ns = int(metadata["started_elapsed_nanos"])
    text_path = request_dir / "normalized.txt"
    if not text_path.exists():
        text_path = request_dir / "original.txt"
    expected = text_path.read_text(encoding="utf-8").strip()
    wav_path = request_dir / "delivered.wav"
    deliveries: list[AudioDelivery] = []
    with (request_dir / "audio.tsv").open(encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle, delimiter="\t"):
            deliveries.append(
                AudioDelivery(
                    arrival_ns=started_ns + int(row["elapsed_ms"]) * 1_000_000,
                    request_id=request_id,
                    segment=int(row["segment"]),
                    wav_path=wav_path,
                    byte_offset=int(row["byte_offset"]),
                    byte_count=int(row["byte_count"]),
                )
            )
    segment_count = 0
    segments_path = request_dir / "segments.tsv"
    if segments_path.exists():
        with segments_path.open(encoding="utf-8", newline="") as handle:
            segment_count = sum(1 for _ in csv.DictReader(handle, delimiter="\t"))
    return deliveries, expected, sample_rate, segment_count


def wav_pcm_slice(path: Path, byte_offset: int, byte_count: int) -> bytes:
    with wave.open(str(path), "rb") as source:
        if source.getnchannels() != 1 or source.getsampwidth() != 2:
            raise ValueError(f"unsupported WAV format: {path}")
        source.setpos(byte_offset // 2)
        data = source.readframes(byte_count // 2)
    if len(data) != byte_count:
        raise ValueError(f"short PCM slice in {path}")
    return data


def reconstruct_timeline(
    deliveries: list[AudioDelivery],
    sample_rate: int,
    destination: Path,
) -> list[dict[str, int]]:
    gaps: list[dict[str, int]] = []
    queue_end_ns: int | None = None
    destination.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(destination), "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(sample_rate)
        for delivery in sorted(deliveries, key=lambda item: item.arrival_ns):
            arrival = delivery.arrival_ns
            if queue_end_ns is None:
                queue_end_ns = arrival
            if arrival > queue_end_ns:
                gap_ns = arrival - queue_end_ns
                gap_frames = round(gap_ns * sample_rate / 1_000_000_000)
                output.writeframesraw(b"\x00\x00" * gap_frames)
                gaps.append(
                    {
                        "request_id": delivery.request_id,
                        "segment": delivery.segment,
                        "duration_ms": round(gap_ns / 1_000_000),
                    }
                )
                queue_end_ns = arrival
            pcm = wav_pcm_slice(
                delivery.wav_path,
                delivery.byte_offset,
                delivery.byte_count,
            )
            output.writeframesraw(pcm)
            duration_ns = delivery.byte_count // 2 * 1_000_000_000 // sample_rate
            queue_end_ns += duration_ns
    return gaps


def detect_silences(path: Path, threshold: int = 98, minimum_ms: int = 500) -> list[dict[str, int]]:
    silences: list[dict[str, int]] = []
    with wave.open(str(path), "rb") as source:
        sample_rate = source.getframerate()
        raw = source.readframes(source.getnframes())
    minimum_samples = minimum_ms * sample_rate // 1_000
    start: int | None = None
    sample_count = len(raw) // 2
    for index in range(sample_count):
        value = int.from_bytes(raw[index * 2 : index * 2 + 2], "little", signed=True)
        if abs(value) <= threshold:
            if start is None:
                start = index
        elif start is not None:
            if index - start >= minimum_samples:
                silences.append(
                    {
                        "start_ms": round(start * 1_000 / sample_rate),
                        "end_ms": round(index * 1_000 / sample_rate),
                        "duration_ms": round((index - start) * 1_000 / sample_rate),
                    }
                )
            start = None
    if start is not None and sample_count - start >= minimum_samples:
        silences.append(
            {
                "start_ms": round(start * 1_000 / sample_rate),
                "end_ms": round(sample_count * 1_000 / sample_rate),
                "duration_ms": round((sample_count - start) * 1_000 / sample_rate),
            }
        )
    return silences


def wav_duration_ms(path: Path) -> int:
    with wave.open(str(path), "rb") as source:
        return round(source.getnframes() * 1_000 / source.getframerate())


def normalized_words(text: str) -> list[str]:
    return re.findall(r"[^\W_]+", text.casefold(), flags=re.UNICODE)


def word_error_rate(expected: str, actual: str) -> float | None:
    reference = normalized_words(expected)
    hypothesis = normalized_words(actual)
    if not reference:
        return None
    previous = list(range(len(hypothesis) + 1))
    for ref_word in reference:
        current = [previous[0] + 1]
        for index, hyp_word in enumerate(hypothesis, start=1):
            current.append(
                min(
                    current[-1] + 1,
                    previous[index] + 1,
                    previous[index - 1] + (ref_word != hyp_word),
                )
            )
        previous = current
    return previous[-1] / len(reference)


def suffix_prefix_overlap(first: str, second: str) -> int:
    left = normalized_words(first)
    right = normalized_words(second)
    for size in range(min(len(left), len(right)), 2, -1):
        if left[-size:] == right[:size]:
            return size
    return 0


def run_parakeet_requests(
    root: Path,
    requests: list[tuple[int, Path]],
    output: Path,
) -> dict:
    python = root / ".venv/bin/python"
    helper = Path(__file__).resolve().with_name("parakeet-batch-transcribe.py")
    if not python.is_file() or not helper.is_file():
        raise FileNotFoundError(f"Parakeet installation not found at {root}")
    manifest = output.with_name("parakeet-manifest.json")
    manifest.write_text(
        json.dumps(
            [
                {"request_id": request_id, "audio": str(audio.resolve())}
                for request_id, audio in requests
            ],
            ensure_ascii=False,
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    subprocess.run(
        [
            str(python),
            str(helper),
            str(manifest),
            str(output),
        ],
        check=True,
    )
    return json.loads(output.read_text(encoding="utf-8"))


def main() -> int:
    args = parse_args()
    capture_dir = args.capture_dir.expanduser().resolve()
    if not (capture_dir / "session.tsv").is_file():
        print("capture_dir is missing session.tsv", file=sys.stderr)
        return 1
    output_dir = (args.output_dir or capture_dir / "analysis").expanduser().resolve()
    output_dir.mkdir(parents=True, exist_ok=True)

    all_deliveries: list[AudioDelivery] = []
    expected_requests: list[tuple[int, str]] = []
    request_audio: list[tuple[int, Path]] = []
    internal_silences: list[dict[str, int]] = []
    sample_rate: int | None = None
    total_segments = 0
    for request_dir in sorted(capture_dir.glob("request-*")):
        if not (request_dir / "audio.tsv").is_file() or not (request_dir / "delivered.wav").is_file():
            continue
        deliveries, expected, current_rate, segment_count = read_deliveries(request_dir)
        if sample_rate is None:
            sample_rate = current_rate
        elif current_rate != sample_rate:
            raise ValueError("sample rate changed inside diagnostic session")
        if deliveries:
            all_deliveries.extend(deliveries)
            expected_requests.append((deliveries[0].request_id, expected))
            request_wav = request_dir / "delivered.wav"
            request_audio.append((deliveries[0].request_id, request_wav))
            duration_ms = wav_duration_ms(request_wav)
            for silence in detect_silences(request_wav):
                if silence["start_ms"] > 100 and silence["end_ms"] < duration_ms - 100:
                    internal_silences.append(
                        {
                            "request_id": deliveries[0].request_id,
                            "request_chars": len(expected),
                            **silence,
                        }
                    )
            total_segments += segment_count

    if not all_deliveries or sample_rate is None:
        print("capture contains no accepted PCM", file=sys.stderr)
        return 1

    timeline = output_dir / "session-estimated-timeline.wav"
    gaps = reconstruct_timeline(all_deliveries, sample_rate, timeline)
    silences = detect_silences(timeline)
    expected_text = " ".join(text for _, text in expected_requests)
    (output_dir / "expected.txt").write_text(expected_text + "\n", encoding="utf-8")

    overlaps = []
    for (first_id, first), (second_id, second) in zip(expected_requests, expected_requests[1:]):
        overlap_words = suffix_prefix_overlap(first, second)
        if overlap_words:
            overlaps.append(
                {
                    "first_request_id": first_id,
                    "second_request_id": second_id,
                    "overlap_words": overlap_words,
                }
            )

    transcript_text = ""
    wer = None
    request_wer_values: list[float] = []
    request_anomalies: list[dict] = []
    parakeet_error = None
    if not args.skip_parakeet:
        try:
            if args.parakeet_root is None:
                raise FileNotFoundError(
                    "pass --parakeet-root or set PARAKEET_TRANSCRIBE_ROOT",
                )
            transcript = run_parakeet_requests(
                args.parakeet_root.expanduser().resolve(),
                request_audio,
                output_dir / "parakeet.json",
            )
            transcript_by_id = {
                int(item["request_id"]): item.get("text", "").strip()
                for item in transcript.get("requests", [])
            }
            transcript_text = " ".join(
                transcript_by_id.get(request_id, "")
                for request_id, _ in expected_requests
            ).strip()
            (output_dir / "transcript.txt").write_text(transcript_text + "\n", encoding="utf-8")
            wer = word_error_rate(expected_text, transcript_text)
            for request_id, reference in expected_requests:
                hypothesis = transcript_by_id.get(request_id, "")
                request_wer = word_error_rate(reference, hypothesis)
                if request_wer is None:
                    continue
                request_wer_values.append(request_wer)
                if len(normalized_words(reference)) >= 5:
                    request_anomalies.append(
                        {
                            "request_id": request_id,
                            "chars": len(reference),
                            "reference_words": len(normalized_words(reference)),
                            "transcript_words": len(normalized_words(hypothesis)),
                            "word_error_rate": request_wer,
                        }
                    )
            request_anomalies = sorted(
                request_anomalies,
                key=lambda item: item["word_error_rate"],
                reverse=True,
            )[:10]
        except (OSError, subprocess.CalledProcessError, ValueError, json.JSONDecodeError) as error:
            parakeet_error = f"{type(error).__name__}: {error}"

    summary = {
        "format": "reading-tts-diagnostic-summary-v1",
        "requests": len(expected_requests),
        "segments": total_segments,
        "audio_deliveries": len(all_deliveries),
        "sample_rate": sample_rate,
        "estimated_buffer_gaps": len(gaps),
        "estimated_gap_total_ms": sum(item["duration_ms"] for item in gaps),
        "estimated_gap_max_ms": max((item["duration_ms"] for item in gaps), default=0),
        "silences_at_least_500ms": len(silences),
        "silence_max_ms": max((item["duration_ms"] for item in silences), default=0),
        "internal_silences_at_least_500ms": len(internal_silences),
        "internal_silence_max_ms": max(
            (item["duration_ms"] for item in internal_silences),
            default=0,
        ),
        "consecutive_text_overlaps": overlaps,
        "parakeet_word_error_rate": wer,
        "parakeet_request_wer_median": (
            statistics.median(request_wer_values) if request_wer_values else None
        ),
        "parakeet_request_wer_p95": (
            sorted(request_wer_values)[max(0, round(0.95 * len(request_wer_values)) - 1)]
            if request_wer_values
            else None
        ),
        "parakeet_request_anomalies": request_anomalies,
        "parakeet_caveat": "ASR proxy only; inspect audio/text before attributing errors to TTS",
        "parakeet_error": parakeet_error,
        "gaps": gaps,
        "silences": silences,
        "internal_silences": internal_silences,
    }
    (output_dir / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(json.dumps({key: value for key, value in summary.items() if key not in {"gaps", "silences"}}, ensure_ascii=False, indent=2))
    print(f"timeline={timeline}")
    print(f"summary={output_dir / 'summary.json'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
