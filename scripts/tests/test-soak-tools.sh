#!/usr/bin/env bash
set -euo pipefail

readonly SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/../.." && pwd)"

fail() {
  printf 'test-soak-tools: FAIL: %s\n' "$*" >&2
  exit 1
}

assert_contains() {
  local expected="$1"
  local file="$2"
  grep -Fqx "$expected" "$file" || fail "missing '$expected' in $file"
}

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/reading-tts-soak-test.XXXXXX")"
cleanup() {
  rm -rf -- "$work_dir"
}
trap cleanup EXIT

fake_adb="$work_dir/fake-adb"
cat > "$fake_adb" <<'ADB'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "${FAKE_ADB_CALLS:?}"

if [[ "${1:-}" == "devices" ]]; then
  printf 'List of devices attached\nBOOX123\tdevice\n'
  exit 0
fi
if [[ "${1:-}" == "version" ]]; then
  printf 'Android Debug Bridge version 1.0.41\n'
  exit 0
fi
if [[ "${1:-}" == "-s" ]]; then
  shift 2
fi
if [[ "${1:-}" == "get-state" ]]; then
  printf 'device\n'
  exit 0
fi
if [[ "${1:-}" == "shell" ]]; then
  shift
  case "${1:-} ${2:-} ${3:-} ${4:-}" in
    'getprop ro.product.manufacturer  '*) printf 'ONYX\n' ;;
    'getprop ro.product.brand  '*) printf 'BOOX\n' ;;
    'getprop ro.product.model  '*) printf 'Go 10.3 Gen2\n' ;;
    'getprop ro.product.device  '*) printf 'Go103\n' ;;
    'getprop ro.build.version.release  '*) printf '15\n' ;;
    'getprop ro.build.version.sdk  '*) printf '35\n' ;;
    'getprop ro.product.cpu.abi  '*) printf 'arm64-v8a\n' ;;
    'date +%s  '*) printf '2000\n' ;;
    'settings get secure tts_default_synth'*) printf 'dev.learningledger.readingtts\n' ;;
    'pm path dev.learningledger.readingtts '*) printf 'package:/data/app/readingtts/base.apk\n' ;;
    'dumpsys package dev.learningledger.readingtts '*) printf '  versionCode=10000\n  versionName=0.1.0\n  primaryCpuAbi=arm64-v8a\n  ReadingTtsService\n' ;;
    'pidof dev.learningledger.readingtts  '*) printf '1234\n' ;;
    'dumpsys meminfo dev.learningledger.readingtts '*) printf 'TOTAL PSS: 120 TOTAL RSS: 180 TOTAL SWAP PSS: 0\n' ;;
    *) exit 0 ;;
  esac
  exit 0
fi
if [[ "${1:-}" == "logcat" ]]; then
  printf '2000.100 I ReadingTtsDiagnostics: component=reading_tts event=first_audio request_id=1 sample_count=4096 ttfa_ms=10\n'
  printf '2000.200 I ReadingTtsDiagnostics: component=reading_tts event=completed request_id=1 emitted_samples=100 total_ms=20\n'
  if [[ "${FAKE_ADB_LOGCAT_EXIT_EARLY:-0}" == "1" ]]; then
    sleep 0.3
    exit 23
  fi
  trap 'exit 0' INT TERM
  while :; do
    sleep 1
  done
fi
exit 0
ADB
chmod +x "$fake_adb"

capture_dir="$work_dir/capture"
calls_file="$work_dir/adb-calls.txt"
FAKE_ADB_CALLS="$calls_file" ADB="$fake_adb" \
  "$PROJECT_ROOT/scripts/capture-soak-adb.sh" \
  --duration 0 --interval 1 --output-dir "$capture_dir" >/dev/null

[[ -f "$capture_dir/COMPLETE" ]] || fail "capture did not write COMPLETE"
if grep -Eiq '(^| )(install|uninstall|force-stop|logcat -c|kill|input)( |$)|settings put' "$calls_file"; then
  fail "capture issued a mutating ADB command"
fi
grep -Fq 'logcat -v epoch -T 2000.000 ReadingTts:V ReadingTtsDiagnostics:V *:S' "$calls_file" || {
  fail "capture did not start the expected filtered continuous logcat stream"
}
if grep -Eq '(^| )logcat .* -d( |$)' "$calls_file"; then
  fail "capture still uses an end-of-window logcat dump"
fi

summary="$work_dir/captured-summary.txt"
"$PROJECT_ROOT/scripts/analyze-soak.sh" "$capture_dir" > "$summary"
assert_contains 'samples_total=1' "$summary"
assert_contains 'pss_kb_first=120' "$summary"
assert_contains 'rss_kb_max=180' "$summary"
assert_contains 'completed=1' "$summary"
assert_contains 'ttfa_ms_p50=10' "$summary"

failed_stream_dir="$work_dir/failed-stream"
failed_stream_output="$work_dir/failed-stream-output.txt"
if FAKE_ADB_CALLS="$calls_file" FAKE_ADB_LOGCAT_EXIT_EARLY=1 ADB="$fake_adb" \
  "$PROJECT_ROOT/scripts/capture-soak-adb.sh" \
  --duration 2 --interval 2 --output-dir "$failed_stream_dir" \
  >"$failed_stream_output" 2>&1; then
  fail "capture accepted an unexpectedly terminated logcat stream"
fi
[[ ! -e "$failed_stream_dir/COMPLETE" ]] || {
  fail "failed logcat stream capture wrote COMPLETE"
}
grep -Fq 'log stream exited unexpectedly during sampling interval (status: 23)' \
  "$failed_stream_output" || {
  fail "capture did not report the unexpected mid-window logcat failure"
}

fixture="$work_dir/fixture"
mkdir -p "$fixture/meminfo"
printf 'done\n' > "$fixture/COMPLETE"
printf 'adb\n' > "$fixture/adb-version.txt"
printf 'device\n' > "$fixture/device-properties.txt"
printf 'default\n' > "$fixture/default-engine.txt"
printf 'package\n' > "$fixture/package-state.txt"
cat > "$fixture/metadata.env" <<'EOF'
format=reading-tts-soak-v1
package=dev.learningledger.readingtts
started_at_utc=2026-07-20T10:00:00Z
duration_seconds=90
interval_seconds=30
serial=BOOX123
default_synth=dev.learningledger.readingtts
EOF
cat > "$fixture/samples.tsv" <<'EOF'
sample_index	timestamp_utc	epoch	pid	pss_kb	rss_kb	status	meminfo_file
0	2026-07-20T10:00:00Z	1000	11	100	200	running	meminfo/000000.txt
1	2026-07-20T10:00:30Z	1030	11	120	190	running	meminfo/000001.txt
2	2026-07-20T10:01:00Z	1060	-	-	-	not_running	meminfo/000002.txt
3	2026-07-20T10:01:30Z	1090	22	90	240	running	meminfo/000003.txt
EOF
for index in 000000 000001 000002 000003; do
  printf 'synthetic %s\n' "$index" > "$fixture/meminfo/$index.txt"
done
cat > "$fixture/logs.txt" <<'EOF'
1000 I ReadingTtsDiagnostics: component=reading_tts event=first_audio request_id=1 sample_count=4096 ttfa_ms=10
1001 I ReadingTtsDiagnostics: component=reading_tts event=completed request_id=1 emitted_samples=100 total_ms=20
1002 I ReadingTtsDiagnostics: component=reading_tts event=first_audio request_id=2 sample_count=4096 ttfa_ms=20
1003 I ReadingTtsDiagnostics: component=reading_tts event=cancelled request_id=2 stage=callback
1004 I ReadingTtsDiagnostics: component=reading_tts event=first_audio request_id=3 sample_count=4096 ttfa_ms=30
1005 I ReadingTtsDiagnostics: component=reading_tts event=failed request_id=3 stage=generation error_type=RuntimeException
1006 I ReadingTtsDiagnostics: component=reading_tts event=first_audio request_id=4 sample_count=4096 ttfa_ms=100
1007 I ReadingTtsDiagnostics: component=reading_tts event=failed request_id=4 stage=callback error_type=OutputRejectedError
EOF

fixture_summary="$work_dir/fixture-summary.txt"
"$PROJECT_ROOT/scripts/analyze-soak.sh" "$fixture" > "$fixture_summary"
for expected in \
  'samples_total=4' \
  'memory_samples=3' \
  'pss_kb_first=100' \
  'pss_kb_last=90' \
  'pss_kb_min=90' \
  'pss_kb_max=120' \
  'pss_kb_delta=-10' \
  'rss_kb_first=200' \
  'rss_kb_last=240' \
  'rss_kb_min=190' \
  'rss_kb_max=240' \
  'rss_kb_delta=40' \
  'distinct_pid_count=2' \
  'pid_values=11,22' \
  'pid_transitions=1' \
  'restart_count=1' \
  'completed=1' \
  'cancelled=1' \
  'failed=2' \
  'ttfa_samples=4' \
  'ttfa_ms_p50=20' \
  'ttfa_ms_p95=100' \
  'ttfa_ms_max=100'; do
  assert_contains "$expected" "$fixture_summary"
done

incomplete="$work_dir/incomplete"
mkdir -p "$incomplete"
if "$PROJECT_ROOT/scripts/analyze-soak.sh" "$incomplete" >/dev/null 2>&1; then
  fail "analyzer accepted an incomplete capture"
fi

printf 'test-soak-tools: PASS\n'
