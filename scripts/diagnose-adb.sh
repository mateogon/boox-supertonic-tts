#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE="dev.learningledger.readingtts"
readonly SERVICE_COMPONENT="dev.learningledger.readingtts/.ReadingTtsService"
readonly BASELINE_PACKAGE="com.k2fsa.sherpa.onnx.tts.engine"

usage() {
  cat <<'EOF'
Collect a bounded, read-only BOOX TTS diagnostic snapshot.

Usage:
  scripts/diagnose-adb.sh [--log-lines N] [--no-logs]

Options:
  --log-lines N  Read at most N recent logcat lines before filtering (default: 500).
  --no-logs      Skip logcat entirely.
  -h, --help     Show this help.

Environment:
  ADB            adb executable (default: adb).
  ADB_SERIAL     Required when more than one usable device is attached.

This script never installs/uninstalls packages, changes settings, launches an
app, clears logcat, freezes/unfreezes apps, or writes to the device. It filters
logs for TTS-related tags and package names and does not print an unbounded
logcat dump.
EOF
}

die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

section() {
  printf '\n== %s ==\n' "$1"
}

adb_bin="${ADB:-adb}"
log_lines=500
include_logs=1

while [[ $# -gt 0 ]]; do
  case "$1" in
    --log-lines)
      [[ $# -ge 2 ]] || die "--log-lines requires a positive integer"
      log_lines="$2"
      shift 2
      ;;
    --no-logs)
      include_logs=0
      shift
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

case "$log_lines" in
  ''|*[!0-9]*) die "--log-lines must be a positive integer" ;;
esac
[[ "$log_lines" -gt 0 && "$log_lines" -le 10000 ]] || {
  die "--log-lines must be between 1 and 10000"
}

if [[ "$adb_bin" == */* ]]; then
  [[ -x "$adb_bin" ]] || die "ADB executable not found or not executable: $adb_bin"
else
  command -v "$adb_bin" >/dev/null 2>&1 || die "adb not found; set ADB to its executable path"
fi

device_rows="$("$adb_bin" devices 2>/dev/null | awk 'NR > 1 && NF >= 2 {print $1 "\t" $2}')"
if [[ -n "${ADB_SERIAL:-}" ]]; then
  selected_serial="$ADB_SERIAL"
  selected_state="$("$adb_bin" -s "$selected_serial" get-state 2>/dev/null || true)"
  [[ "$selected_state" == "device" ]] || {
    die "ADB_SERIAL '$selected_serial' is not authorized and online (state: ${selected_state:-missing})"
  }
else
  selected_serial="$(printf '%s\n' "$device_rows" | awk '$2 == "device" {print $1}')"
  device_count="$(printf '%s\n' "$selected_serial" | awk 'NF {count++} END {print count+0}')"
  if [[ "$device_count" -eq 0 ]]; then
    printf '%s\n' "$device_rows" >&2
    die "no authorized online ADB device; unlock BOOX and accept debugging"
  fi
  [[ "$device_count" -eq 1 ]] || die "multiple ADB devices are online; set ADB_SERIAL"
fi

adb_cmd=("$adb_bin" -s "$selected_serial")

section "Device (read-only)"
printf 'serial=%s\n' "$selected_serial"
printf 'model=%s\n' "$("${adb_cmd[@]}" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
printf 'device=%s\n' "$("${adb_cmd[@]}" shell getprop ro.product.device 2>/dev/null | tr -d '\r')"
printf 'android=%s\n' "$("${adb_cmd[@]}" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')"
printf 'sdk=%s\n' "$("${adb_cmd[@]}" shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')"
printf 'abi=%s\n' "$("${adb_cmd[@]}" shell getprop ro.product.cpu.abi 2>/dev/null | tr -d '\r')"

section "TTS state (read-only)"
printf 'default_synth=%s\n' "$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | tr -d '\r' | tail -n 1)"
printf 'new_package_path=%s\n' "$("${adb_cmd[@]}" shell pm path "$PACKAGE" 2>/dev/null | tr -d '\r' | paste -sd ',' -)"
printf 'baseline_package_path=%s\n' "$("${adb_cmd[@]}" shell pm path "$BASELINE_PACKAGE" 2>/dev/null | tr -d '\r' | paste -sd ',' -)"
printf 'registered_service=%s\n' "$SERVICE_COMPONENT"
"${adb_cmd[@]}" shell cmd package query-services -a android.intent.action.TTS_SERVICE 2>/dev/null \
  | tr -d '\r' \
  | grep -E -A 3 -B 2 "${PACKAGE//./\\.}|${BASELINE_PACKAGE//./\\.}" \
  | head -n 80 || true

for inspected_package in "$PACKAGE" "$BASELINE_PACKAGE"; do
  section "Package: $inspected_package"
  package_dump="$("${adb_cmd[@]}" shell dumpsys package "$inspected_package" 2>/dev/null | tr -d '\r' || true)"
  if [[ -z "$package_dump" ]]; then
    printf 'not installed or package manager returned no data\n'
    continue
  fi
  printf '%s\n' "$package_dump" \
    | grep -E -m 30 'versionCode=|versionName=|primaryCpuAbi=|secondaryCpuAbi=|nativeLibraryDir=|User 0:|enabled=|stopped=|pkgFlags=' || true

  disabled="$("${adb_cmd[@]}" shell pm list packages -d "$inspected_package" 2>/dev/null | tr -d '\r')"
  if printf '%s\n' "$disabled" | grep -Fq "package:$inspected_package"; then
    printf 'disabled=true\n'
  else
    printf 'disabled=false\n'
  fi

  standby="$("${adb_cmd[@]}" shell am get-standby-bucket "$inspected_package" 2>/dev/null | tr -d '\r' | tail -n 1 || true)"
  printf 'standby_bucket=%s\n' "${standby:-unavailable}"

  printf 'background_appops:\n'
  "${adb_cmd[@]}" shell cmd appops get "$inspected_package" RUN_IN_BACKGROUND 2>/dev/null \
    | tr -d '\r' | head -n 8 || printf 'unavailable\n'

  pid="$("${adb_cmd[@]}" shell pidof "$inspected_package" 2>/dev/null | tr -d '\r' | awk '{print $1}' || true)"
  printf 'pid=%s\n' "${pid:-not-running}"
  if [[ -n "$pid" ]]; then
    printf 'memory_summary:\n'
    "${adb_cmd[@]}" shell dumpsys meminfo "$inspected_package" 2>/dev/null \
      | tr -d '\r' \
      | grep -E -m 20 'TOTAL PSS:|TOTAL RSS:|TOTAL SWAP PSS:|TOTAL[[:space:]]|Native Heap|Java Heap|App Summary|Dalvik Heap' || true
  fi
done

if [[ "$include_logs" -eq 1 ]]; then
  section "Recent filtered TTS logs (last $log_lines logcat lines)"
  "${adb_cmd[@]}" logcat -d -t "$log_lines" 2>/dev/null \
    | grep -E -i 'ReadingTts|dev\.learningledger\.readingtts|com\.k2fsa\.sherpa\.onnx\.tts\.engine|TtsProvider|TextToSpeech|TtsService|sherpa|supertonic|speech bag' \
    | tail -n 250 || printf 'No matching lines in the bounded window.\n'
else
  section "Logs"
  printf 'Skipped by --no-logs.\n'
fi

printf '\nSnapshot complete. No device state was changed.\n'
