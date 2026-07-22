#!/usr/bin/env bash
set -euo pipefail

readonly SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
readonly PACKAGE="dev.learningledger.readingtts"

usage() {
  cat <<'EOF'
Capture a read-only BOOX TTS soak-test evidence bundle.

Usage:
  scripts/capture-soak-adb.sh [options]

Options:
  --serial SERIAL      Select one authorized BOOX (fallback: ADB_SERIAL).
  --duration SECONDS   Wall-clock capture duration (default: 1800).
  --interval SECONDS   Sampling interval (default: 30).
  --output-dir PATH    New local evidence directory. By default a timestamped
                       directory is created below build/soak/.
  -h, --help           Show this help.

Environment:
  ADB                  adb executable (default: adb).
  ADB_SERIAL           Serial fallback when --serial is omitted.

Device safety: this script only reads getprop, settings, package state,
process IDs, meminfo, device time, and streams filtered ReadingTts logcat
entries. It never changes device state.
EOF
}

die() {
  printf 'capture-soak: error: %s\n' "$*" >&2
  exit 1
}

require_nonnegative_integer() {
  local label="$1"
  local value="$2"
  case "$value" in
    ''|*[!0-9]*) die "$label must be a non-negative integer" ;;
  esac
}

require_positive_integer() {
  local label="$1"
  local value="$2"
  require_nonnegative_integer "$label" "$value"
  [[ "$value" -gt 0 ]] || die "$label must be greater than zero"
}

single_line() {
  tr -d '\r' | tr '\n\t' '  '
}

logcat_pid=""

cleanup() {
  if [[ -n "$logcat_pid" ]]; then
    if kill -0 "$logcat_pid" 2>/dev/null; then
      kill "$logcat_pid" 2>/dev/null || true
    fi
    wait "$logcat_pid" 2>/dev/null || true
    logcat_pid=""
  fi
}

on_signal() {
  exit 130
}

trap cleanup EXIT
trap on_signal INT TERM

assert_logcat_alive() {
  local context="$1"
  local stream_status
  if kill -0 "$logcat_pid" 2>/dev/null; then
    return 0
  fi
  if wait "$logcat_pid"; then
    stream_status=0
  else
    stream_status=$?
  fi
  logcat_pid=""
  die "filtered ReadingTts log stream exited unexpectedly $context (status: $stream_status); bundle left incomplete"
}

sleep_with_logcat_guard() {
  local remaining="$1"
  local sleep_slice
  while [[ "$remaining" -gt 0 ]]; do
    sleep_slice=1
    [[ "$remaining" -lt "$sleep_slice" ]] && sleep_slice="$remaining"
    sleep "$sleep_slice"
    assert_logcat_alive "during sampling interval"
    remaining=$((remaining - sleep_slice))
  done
}

stop_logcat_stream() {
  assert_logcat_alive "before intentional shutdown"
  if ! kill "$logcat_pid" 2>/dev/null; then
    assert_logcat_alive "while requesting intentional shutdown"
  fi
  wait "$logcat_pid" 2>/dev/null || true
  logcat_pid=""
}

adb_bin="${ADB:-adb}"
selected_serial="${ADB_SERIAL:-}"
duration_seconds=1800
interval_seconds=30
output_dir=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial)
      [[ $# -ge 2 ]] || die "--serial requires a value"
      selected_serial="$2"
      shift 2
      ;;
    --duration)
      [[ $# -ge 2 ]] || die "--duration requires seconds"
      duration_seconds="$2"
      shift 2
      ;;
    --interval)
      [[ $# -ge 2 ]] || die "--interval requires seconds"
      interval_seconds="$2"
      shift 2
      ;;
    --output-dir)
      [[ $# -ge 2 ]] || die "--output-dir requires a path"
      output_dir="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "unknown option: $1 (use --help)"
      ;;
  esac
done

require_nonnegative_integer "--duration" "$duration_seconds"
require_positive_integer "--interval" "$interval_seconds"

if [[ "$adb_bin" == */* ]]; then
  [[ -x "$adb_bin" ]] || die "ADB executable is missing or not executable: $adb_bin"
else
  command -v "$adb_bin" >/dev/null 2>&1 || die "adb not found; set ADB to its executable path"
fi

device_rows="$("$adb_bin" devices 2>/dev/null | awk 'NR > 1 && NF >= 2 {print $1 "\t" $2}')"

boox_identity() {
  local serial="$1"
  local manufacturer brand model identity
  manufacturer="$("$adb_bin" -s "$serial" shell getprop ro.product.manufacturer 2>/dev/null | single_line)"
  brand="$("$adb_bin" -s "$serial" shell getprop ro.product.brand 2>/dev/null | single_line)"
  model="$("$adb_bin" -s "$serial" shell getprop ro.product.model 2>/dev/null | single_line)"
  identity="$manufacturer $brand $model"
  if printf '%s\n' "$identity" | grep -Eiq 'onyx|boox'; then
    printf '%s\n' "$identity"
    return 0
  fi
  return 1
}

if [[ -n "$selected_serial" ]]; then
  selected_state="$("$adb_bin" -s "$selected_serial" get-state 2>/dev/null || true)"
  [[ "$selected_state" == "device" ]] || {
    die "serial '$selected_serial' is not authorized and online (state: ${selected_state:-missing})"
  }
  selected_identity="$(boox_identity "$selected_serial" || true)"
  [[ -n "$selected_identity" ]] || die "serial '$selected_serial' is authorized but is not identified as BOOX/ONYX"
else
  boox_serials=()
  boox_identities=()
  while IFS=$'\t' read -r serial state; do
    [[ -n "$serial" && "$state" == "device" ]] || continue
    identity="$(boox_identity "$serial" || true)"
    if [[ -n "$identity" ]]; then
      boox_serials+=("$serial")
      boox_identities+=("$identity")
    fi
  done <<< "$device_rows"

  [[ "${#boox_serials[@]}" -gt 0 ]] || die "no authorized online BOOX/ONYX device found"
  [[ "${#boox_serials[@]}" -eq 1 ]] || {
    die "multiple authorized BOOX devices found; pass --serial or set ADB_SERIAL"
  }
  selected_serial="${boox_serials[0]}"
  selected_identity="${boox_identities[0]}"
fi

adb_cmd=("$adb_bin" -s "$selected_serial")
started_at_utc="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
started_epoch="$(date -u '+%s')"
device_started_epoch="$("${adb_cmd[@]}" shell date +%s 2>/dev/null | tr -d '\r' | tail -n 1)"
case "$device_started_epoch" in
  ''|*[!0-9]*) die "device did not return a valid epoch timestamp" ;;
esac

if [[ -z "$output_dir" ]]; then
  safe_serial="$(printf '%s' "$selected_serial" | tr -c 'A-Za-z0-9._-' '_')"
  compact_timestamp="$(date -u '+%Y%m%dT%H%M%SZ')"
  output_dir="$PROJECT_ROOT/build/soak/$compact_timestamp-$safe_serial"
fi
[[ ! -e "$output_dir" ]] || die "output directory already exists: $output_dir"
mkdir -p -- "$output_dir/meminfo"

"$adb_bin" version > "$output_dir/adb-version.txt"
{
  printf 'serial=%s\n' "$selected_serial"
  printf 'identity=%s\n' "$selected_identity"
  for property in \
    ro.product.manufacturer \
    ro.product.brand \
    ro.product.model \
    ro.product.device \
    ro.build.version.release \
    ro.build.version.sdk \
    ro.product.cpu.abi; do
    value="$("${adb_cmd[@]}" shell getprop "$property" 2>/dev/null | single_line)"
    printf '%s=%s\n' "$property" "$value"
  done
} > "$output_dir/device-properties.txt"

default_synth="$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | single_line)"
printf 'tts_default_synth=%s\n' "${default_synth:-null}" > "$output_dir/default-engine.txt"

{
  "${adb_cmd[@]}" shell pm path "$PACKAGE" 2>/dev/null | tr -d '\r' || true
  "${adb_cmd[@]}" shell dumpsys package "$PACKAGE" 2>/dev/null \
    | tr -d '\r' \
    | grep -E -m 20 'versionCode=|versionName=|primaryCpuAbi=|enabled=|ReadingTtsService' || true
} > "$output_dir/package-state.txt"

{
  printf 'format=reading-tts-soak-v1\n'
  printf 'package=%s\n' "$PACKAGE"
  printf 'started_at_utc=%s\n' "$started_at_utc"
  printf 'started_epoch=%s\n' "$started_epoch"
  printf 'device_started_epoch=%s\n' "$device_started_epoch"
  printf 'duration_seconds=%s\n' "$duration_seconds"
  printf 'interval_seconds=%s\n' "$interval_seconds"
  printf 'serial=%s\n' "$selected_serial"
  printf 'device_identity=%s\n' "$selected_identity"
  printf 'default_synth=%s\n' "${default_synth:-null}"
} > "$output_dir/metadata.env"

printf 'sample_index\ttimestamp_utc\tepoch\tpid\tpss_kb\trss_kb\tstatus\tmeminfo_file\n' \
  > "$output_dir/samples.tsv"

"${adb_cmd[@]}" logcat -v epoch -T "${device_started_epoch}.000" \
  'ReadingTts:V' 'ReadingTtsDiagnostics:V' '*:S' \
  > "$output_dir/logs.txt" 2> "$output_dir/logcat.stderr.txt" &
logcat_pid=$!

# Give adb a bounded startup window so immediate option/device failures are
# detected before the soak is allowed to produce samples or COMPLETE.
sleep 0.1
assert_logcat_alive "during startup"

sample_index=0
while :; do
  assert_logcat_alive "before sample $sample_index"
  sample_epoch="$(date -u '+%s')"
  sample_timestamp="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
  pid="$("${adb_cmd[@]}" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' | awk '{print $1}' || true)"
  meminfo_relative="meminfo/$(printf '%06d' "$sample_index").txt"
  meminfo_file="$output_dir/$meminfo_relative"

  if ! "${adb_cmd[@]}" shell dumpsys meminfo "$PACKAGE" 2>/dev/null | tr -d '\r' > "$meminfo_file"; then
    die "ADB meminfo capture failed at sample $sample_index; bundle left incomplete"
  fi

  pss_kb="$(sed -n 's/.*TOTAL PSS:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$meminfo_file" | tail -n 1)"
  rss_kb="$(sed -n 's/.*TOTAL RSS:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$meminfo_file" | tail -n 1)"
  if [[ -z "$pss_kb" ]]; then
    pss_kb="$(awk '$1 == "TOTAL" && $2 ~ /^[0-9]+$/ {print $2; exit}' "$meminfo_file")"
  fi
  if [[ -z "$rss_kb" ]]; then
    rss_kb="$(awk '$1 == "TOTAL" && NF >= 6 && $6 ~ /^[0-9]+$/ {print $6; exit}' "$meminfo_file")"
  fi

  if [[ -n "$pid" ]]; then
    status="running"
    [[ -n "$pss_kb" ]] || pss_kb="-"
    [[ -n "$rss_kb" ]] || rss_kb="-"
  else
    status="not_running"
    pid="-"
    pss_kb="-"
    rss_kb="-"
  fi

  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
    "$sample_index" "$sample_timestamp" "$sample_epoch" "$pid" \
    "$pss_kb" "$rss_kb" "$status" "$meminfo_relative" \
    >> "$output_dir/samples.tsv"

  elapsed=$((sample_epoch - started_epoch))
  [[ "$elapsed" -ge "$duration_seconds" ]] && break
  remaining=$((duration_seconds - elapsed))
  sleep_seconds="$interval_seconds"
  [[ "$remaining" -lt "$sleep_seconds" ]] && sleep_seconds="$remaining"
  sleep_with_logcat_guard "$sleep_seconds"
  sample_index=$((sample_index + 1))
done

stop_logcat_stream

completed_at_utc="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
{
  printf 'completed_at_utc=%s\n' "$completed_at_utc"
  printf 'samples=%s\n' "$((sample_index + 1))"
} > "$output_dir/COMPLETE"

printf 'Read-only soak capture complete: %s\n' "$output_dir"
