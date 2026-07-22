#!/usr/bin/env bash
set -euo pipefail

readonly SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
readonly PACKAGE="dev.learningledger.readingtts"
readonly SERVICE_COMPONENT="dev.learningledger.readingtts/.ReadingTtsService"
readonly BASELINE_PACKAGE="com.k2fsa.sherpa.onnx.tts.engine"

usage() {
  cat <<'EOF'
Install BOOX Reading TTS side-by-side with the accepted baseline engine.

Usage:
  scripts/install-adb.sh [--apk PATH] [--set-default] [--dry-run]

Options:
  --apk PATH     APK to install (default: app/build/outputs/apk/debug/app-debug.apk).
  --set-default  After package/service verification, explicitly select the new
                 package as Android's default TTS synth.
  --dry-run      Print the mutating commands without contacting a device.
  -h, --help     Show this help.

Environment:
  ADB            adb executable (default: adb).
  ADB_SERIAL     Required when more than one usable device is attached.

Safety contract:
  * Installation always uses adb install --no-incremental -r.
  * The accepted baseline package is never uninstalled.
  * The current default synth is captured before installation.
  * The default synth is not changed unless --set-default is supplied.
  * There is deliberately no uninstall option.
EOF
}

die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

adb_bin="${ADB:-adb}"
apk_path="$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk"
set_default=0
dry_run=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --apk)
      [[ $# -ge 2 ]] || die "--apk requires a path"
      apk_path="$2"
      shift 2
      ;;
    --set-default)
      set_default=1
      shift
      ;;
    --dry-run)
      dry_run=1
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

[[ -f "$apk_path" ]] || die "APK not found: $apk_path"

if [[ "$dry_run" -eq 1 ]]; then
  printf 'DRY RUN: no device was contacted.\n'
  printf 'Would capture: settings get secure tts_default_synth\n'
  printf 'Would capture baseline presence: pm path %s\n' "$BASELINE_PACKAGE"
  printf 'Would run:'
  printf ' %q' "$adb_bin"
  if [[ -n "${ADB_SERIAL:-}" ]]; then
    printf ' %q' -s "$ADB_SERIAL"
  fi
  printf ' %q' install --no-incremental -r "$apk_path"
  printf '\n'
  printf 'Would verify package %s and service %s before any default change.\n' "$PACKAGE" "$SERVICE_COMPONENT"
  if [[ "$set_default" -eq 1 ]]; then
    printf 'Would then explicitly set secure tts_default_synth to %s.\n' "$PACKAGE"
  else
    printf 'Would leave secure tts_default_synth unchanged.\n'
  fi
  exit 0
fi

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
    die "no authorized online ADB device; unlock BOOX and accept USB debugging"
  fi
  [[ "$device_count" -eq 1 ]] || die "multiple ADB devices are online; set ADB_SERIAL"
fi

adb_cmd=("$adb_bin" -s "$selected_serial")

default_before="$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | tr -d '\r' | tail -n 1)"
[[ -n "$default_before" ]] || default_before="null"

if "${adb_cmd[@]}" shell pm path "$BASELINE_PACKAGE" 2>/dev/null | grep -q '^package:'; then
  baseline_before="present"
else
  baseline_before="absent"
fi

if "${adb_cmd[@]}" shell pm path "$PACKAGE" 2>/dev/null | grep -q '^package:'; then
  package_before="present"
else
  package_before="absent"
fi

state_dir="$REPO_ROOT/build/device-state"
mkdir -p "$state_dir"
timestamp="$(date -u '+%Y%m%dT%H%M%SZ')"
state_file="$state_dir/pre-install-$timestamp.txt"
if command -v shasum >/dev/null 2>&1; then
  apk_sha="$(shasum -a 256 "$apk_path" | awk '{print $1}')"
elif command -v sha256sum >/dev/null 2>&1; then
  apk_sha="$(sha256sum "$apk_path" | awk '{print $1}')"
else
  apk_sha="unavailable"
fi

{
  printf 'captured_at_utc=%s\n' "$timestamp"
  printf 'device_serial=%s\n' "$selected_serial"
  printf 'apk=%s\n' "$apk_path"
  printf 'apk_sha256=%s\n' "$apk_sha"
  printf 'default_tts_before=%s\n' "$default_before"
  printf 'baseline_package_before=%s\n' "$baseline_before"
  printf 'new_package_before=%s\n' "$package_before"
} > "$state_file"

printf 'Pre-install state: %s\n' "$state_file"
printf 'Default before install: %s\n' "$default_before"
printf 'Baseline before install: %s\n' "$baseline_before"

# BOOX rejects or can remove apps during incremental installation. This flag is
# a frozen project invariant; do not replace it with adb's default behavior.
"${adb_cmd[@]}" install --no-incremental -r "$apk_path"

package_path="$("${adb_cmd[@]}" shell pm path "$PACKAGE" 2>/dev/null | tr -d '\r')"
printf '%s\n' "$package_path" | grep -q '^package:' || {
  die "adb reported install completion but package $PACKAGE is not installed"
}

service_dump="$("${adb_cmd[@]}" shell cmd package query-services -a android.intent.action.TTS_SERVICE 2>/dev/null | tr -d '\r' || true)"
if ! printf '%s\n' "$service_dump" | grep -Fq "$PACKAGE"; then
  package_dump="$("${adb_cmd[@]}" shell dumpsys package "$PACKAGE" 2>/dev/null | tr -d '\r')"
  printf '%s\n' "$package_dump" | grep -Fq "ReadingTtsService" || {
    die "package installed, but $SERVICE_COMPONENT is not registered as a TTS service"
  }
fi

if [[ "$baseline_before" == "present" ]]; then
  "${adb_cmd[@]}" shell pm path "$BASELINE_PACKAGE" 2>/dev/null | grep -q '^package:' || {
    die "baseline package disappeared after installation; stop and use documented rollback"
  }
fi

default_after_install="$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | tr -d '\r' | tail -n 1)"
[[ -n "$default_after_install" ]] || default_after_install="null"

if [[ "$default_after_install" != "$default_before" ]]; then
  printf 'error: default synth changed unexpectedly from %s to %s\n' "$default_before" "$default_after_install" >&2
  printf 'Restore explicitly after review with:\n  %q -s %q shell settings put secure tts_default_synth %q\n' \
    "$adb_bin" "$selected_serial" "$default_before" >&2
  exit 1
fi

if [[ "$set_default" -eq 1 ]]; then
  "${adb_cmd[@]}" shell settings put secure tts_default_synth "$PACKAGE"
  selected_default="$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | tr -d '\r' | tail -n 1)"
  [[ "$selected_default" == "$PACKAGE" ]] || {
    die "requested default change did not persist (observed: ${selected_default:-empty})"
  }
  printf 'Default TTS explicitly changed to: %s\n' "$PACKAGE"
else
  printf 'Default TTS preserved: %s\n' "$default_before"
fi

printf 'Installed package: %s\n' "$package_path"
printf 'Registered service: %s\n' "$SERVICE_COMPONENT"
printf 'Baseline coexistence: %s\n' "$baseline_before"
printf '\nRollback guidance (no automatic uninstall):\n'
if [[ "$default_before" != "null" ]]; then
  printf '  Restore the previous default:\n  %q -s %q shell settings put secure tts_default_synth %q\n' \
    "$adb_bin" "$selected_serial" "$default_before"
fi
printf '  Accepted baseline package: %s\n' "$BASELINE_PACKAGE"
printf '  Canonical rollback steps: docs/BOOX_SETUP.md\n'
