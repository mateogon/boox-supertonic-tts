#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE="dev.learningledger.readingtts"
readonly SERVICE_COMPONENT="dev.learningledger.readingtts/.ReadingTtsService"
readonly BASELINE_PACKAGE="com.k2fsa.sherpa.onnx.tts.engine"
readonly EXPECTED_VERSION_NAME="0.1.0"
readonly EXPECTED_VERSION_CODE="10000"

usage() {
  cat <<'EOF'
Validate BOOX package/service state without changing the device.

Usage:
  scripts/validate-device.sh [--expect-default any|new|baseline|PACKAGE]

Options:
  --expect-default VALUE  Require the reported default synth. Values "new" and
                          "baseline" expand to the project's package IDs;
                          "any" only reports it (default: any).
  -h, --help              Show this help.

Environment:
  ADB                     adb executable (default: adb).
  ADB_SERIAL              Required when more than one usable device is attached.

Checks package/version/ABI, TTS service registration, enabled state, accepted
baseline coexistence, device ABI, and the current default synth. The script is
strictly read-only.
EOF
}

die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

pass() {
  pass_count=$((pass_count + 1))
  printf 'PASS  %s\n' "$*"
}

fail() {
  fail_count=$((fail_count + 1))
  printf 'FAIL  %s\n' "$*" >&2
}

info() {
  printf 'INFO  %s\n' "$*"
}

adb_bin="${ADB:-adb}"
expect_default="any"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --expect-default)
      [[ $# -ge 2 ]] || die "--expect-default requires a value"
      expect_default="$2"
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

case "$expect_default" in
  any) expected_default_package="" ;;
  new) expected_default_package="$PACKAGE" ;;
  baseline) expected_default_package="$BASELINE_PACKAGE" ;;
  *) expected_default_package="$expect_default" ;;
esac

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
pass_count=0
fail_count=0

info "device serial: $selected_serial"

device_abi="$("${adb_cmd[@]}" shell getprop ro.product.cpu.abi 2>/dev/null | tr -d '\r' | tail -n 1)"
if [[ "$device_abi" == "arm64-v8a" ]]; then
  pass "device ABI is arm64-v8a"
else
  fail "device ABI is '${device_abi:-unknown}', expected arm64-v8a"
fi

package_path="$("${adb_cmd[@]}" shell pm path "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
if printf '%s\n' "$package_path" | grep -q '^package:'; then
  pass "new package is installed: $PACKAGE"
else
  fail "new package is missing: $PACKAGE"
fi

baseline_path="$("${adb_cmd[@]}" shell pm path "$BASELINE_PACKAGE" 2>/dev/null | tr -d '\r' || true)"
if printf '%s\n' "$baseline_path" | grep -q '^package:'; then
  pass "accepted baseline coexists: $BASELINE_PACKAGE"
else
  fail "accepted baseline package is missing: $BASELINE_PACKAGE"
fi

package_dump="$("${adb_cmd[@]}" shell dumpsys package "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
version_name="$(printf '%s\n' "$package_dump" | sed -n 's/^[[:space:]]*versionName=//p' | head -n 1)"
version_code="$(printf '%s\n' "$package_dump" | sed -n 's/.*versionCode=\([0-9][0-9]*\).*/\1/p' | head -n 1)"
primary_abi="$(printf '%s\n' "$package_dump" | sed -n 's/^[[:space:]]*primaryCpuAbi=//p' | head -n 1)"
native_dir="$(printf '%s\n' "$package_dump" | sed -n 's/^[[:space:]]*nativeLibraryDir=//p' | head -n 1)"

if [[ "$version_name" == "$EXPECTED_VERSION_NAME" ]]; then
  pass "versionName=$version_name"
else
  fail "versionName='${version_name:-missing}', expected $EXPECTED_VERSION_NAME"
fi

if [[ "$version_code" == "$EXPECTED_VERSION_CODE" ]]; then
  pass "versionCode=$version_code"
else
  fail "versionCode='${version_code:-missing}', expected $EXPECTED_VERSION_CODE"
fi

if [[ "$primary_abi" == "arm64-v8a" || "$native_dir" == *"arm64"* ]]; then
  pass "installed native ABI is arm64 (${primary_abi:-nativeLibraryDir=$native_dir})"
else
  fail "could not prove installed arm64 ABI (primaryCpuAbi='${primary_abi:-missing}', nativeLibraryDir='${native_dir:-missing}')"
fi

disabled_packages="$("${adb_cmd[@]}" shell pm list packages -d "$PACKAGE" 2>/dev/null | tr -d '\r')"
enabled_packages="$("${adb_cmd[@]}" shell pm list packages -e "$PACKAGE" 2>/dev/null | tr -d '\r')"
if printf '%s\n' "$disabled_packages" | grep -Fq "package:$PACKAGE"; then
  fail "new package is disabled/frozen at PackageManager level"
elif printf '%s\n' "$enabled_packages" | grep -Fq "package:$PACKAGE"; then
  pass "new package is enabled"
else
  fail "PackageManager did not report the new package as enabled"
fi

service_dump="$("${adb_cmd[@]}" shell cmd package query-services -a android.intent.action.TTS_SERVICE 2>/dev/null | tr -d '\r' || true)"
if printf '%s\n' "$service_dump" | grep -Fq "$PACKAGE"; then
  pass "TTS service action resolves to $PACKAGE"
elif printf '%s\n' "$package_dump" | grep -Fq "ReadingTtsService" && \
     printf '%s\n' "$package_dump" | grep -Fq "android.intent.action.TTS_SERVICE"; then
  pass "TTS service is registered (package-dump fallback)"
else
  fail "could not resolve registered TTS service $SERVICE_COMPONENT"
fi

default_synth="$("${adb_cmd[@]}" shell settings get secure tts_default_synth 2>/dev/null | tr -d '\r' | tail -n 1)"
info "default synth: ${default_synth:-null}"
if [[ -n "$expected_default_package" ]]; then
  if [[ "$default_synth" == "$expected_default_package" ]]; then
    pass "default synth matches expected package"
  else
    fail "default synth '$default_synth' does not match '$expected_default_package'"
  fi
elif [[ "$default_synth" == "$PACKAGE" || "$default_synth" == "$BASELINE_PACKAGE" ]]; then
  pass "default synth is one of the coexisting project engines"
else
  info "default synth is external; package/service validation is otherwise independent"
fi

printf '\nValidation summary: %s passed, %s failed. No device state was changed.\n' "$pass_count" "$fail_count"
[[ "$fail_count" -eq 0 ]]
