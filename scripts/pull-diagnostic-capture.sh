#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE="dev.learningledger.readingtts"
readonly REMOTE_ROOT="/sdcard/Android/data/$PACKAGE/files/diagnostic-captures"
readonly SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"

usage() {
  cat <<'EOF'
Pull one completed or partial Reading TTS diagnostic session without mutating the BOOX.

Usage:
  scripts/pull-diagnostic-capture.sh [--serial SERIAL] [--session ID] [--output-dir PATH]

Defaults to the lexicographically latest timestamped session and writes it below
build/diagnostic-captures/. Set ADB or ADB_SERIAL when needed.
EOF
}

die() {
  printf 'pull-diagnostic-capture: error: %s\n' "$*" >&2
  exit 1
}

adb_bin="${ADB:-adb}"
serial="${ADB_SERIAL:-}"
session_id=""
output_dir=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial) [[ $# -ge 2 ]] || die "--serial requires a value"; serial="$2"; shift 2 ;;
    --session) [[ $# -ge 2 ]] || die "--session requires a value"; session_id="$2"; shift 2 ;;
    --output-dir) [[ $# -ge 2 ]] || die "--output-dir requires a value"; output_dir="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) die "unknown option: $1" ;;
  esac
done

command -v "$adb_bin" >/dev/null 2>&1 || die "adb not found"
if [[ -z "$serial" ]]; then
  serial="$($adb_bin devices | awk 'NR > 1 && $2 == "device" {print $1}')"
  count="$(printf '%s\n' "$serial" | awk 'NF {count++} END {print count+0}')"
  [[ "$count" -eq 1 ]] || die "expected one authorized device; pass --serial"
fi
[[ "$($adb_bin -s "$serial" get-state 2>/dev/null || true)" == "device" ]] || {
  die "device '$serial' is not authorized and online"
}

if [[ -z "$session_id" ]]; then
  session_id="$($adb_bin -s "$serial" shell ls -1 "$REMOTE_ROOT" 2>/dev/null \
    | tr -d '\r' | awk 'NF' | sort | tail -n 1)"
fi
[[ "$session_id" =~ ^[A-Za-z0-9._-]+$ ]] || die "invalid or missing session id"

if [[ -z "$output_dir" ]]; then
  output_dir="$PROJECT_ROOT/build/diagnostic-captures/$session_id"
fi
[[ ! -e "$output_dir" ]] || die "output already exists: $output_dir"
mkdir -p -- "$(dirname -- "$output_dir")"

remote="$REMOTE_ROOT/$session_id"
"$adb_bin" -s "$serial" shell test -f "$remote/session.tsv" >/dev/null 2>&1 || {
  die "session not found on device: $session_id"
}
"$adb_bin" -s "$serial" pull "$remote" "$output_dir" >/dev/null
[[ -s "$output_dir/session.tsv" ]] || die "pulled session is missing session.tsv"

printf 'session=%s\noutput=%s\n' "$session_id" "$output_dir"
