#!/usr/bin/env bash
set -euo pipefail

readonly SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/../.." && pwd)"
temporary_dir="$(mktemp -d)"
trap 'rm -rf -- "$temporary_dir"' EXIT

capture="$temporary_dir/capture"
request="$capture/request-000001"
mkdir -p -- "$request"

printf 'format\treading-tts-diagnostic-v1\n' > "$capture/session.tsv"
printf 'request_id\t1\nsample_rate\t1000\nstarted_elapsed_nanos\t1000000000\n' > "$request/request.tsv"
printf 'Una prueba breve.\n' > "$request/normalized.txt"
printf 'segment\tchars\tcodepoints\tterminal\tsha256\tfile\n0\t18\t18\tU+002E\tx\tsegment-000.txt\n' > "$request/segments.tsv"
printf 'Una prueba breve.\n' > "$request/segment-000.txt"
printf 'elapsed_ms\tsegment\tbyte_offset\tbyte_count\tqueued_audio_ms\testimated_underrun_ms\n0\t0\t0\t200\t100\t0\n250\t0\t200\t200\t100\t150\n' > "$request/audio.tsv"

python3 - "$request/delivered.wav" <<'PY'
import sys, wave
with wave.open(sys.argv[1], "wb") as output:
    output.setnchannels(1)
    output.setsampwidth(2)
    output.setframerate(1000)
    output.writeframes((b"\x00\x10" * 100) + (b"\x00\x10" * 100))
PY

output="$temporary_dir/analysis"
python3 "$PROJECT_ROOT/scripts/analyze-diagnostic-capture.py" \
  "$capture" --skip-parakeet --output-dir "$output" > "$temporary_dir/stdout.txt"

grep -q '"requests": 1' "$output/summary.json"
grep -q '"estimated_buffer_gaps": 1' "$output/summary.json"
grep -q '"estimated_gap_max_ms": 150' "$output/summary.json"
test -s "$output/session-estimated-timeline.wav"
test -s "$output/expected.txt"

"$PROJECT_ROOT/scripts/pull-diagnostic-capture.sh" --help >/dev/null
printf 'diagnostic-tools-test=pass\n'
