#!/usr/bin/env bash
set -euo pipefail

readonly SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

usage() {
  cat <<'EOF'
Build the BOOX Reading TTS APK without touching a device.

Usage:
  scripts/build-apk.sh [--variant debug|release] [--clean]

Options:
  --variant NAME  Gradle variant to assemble (default: debug).
  --clean         Run Gradle clean before assembling.
  -h, --help      Show this help.

Environment:
  JAVA_HOME        JDK 17+ used by Gradle. If unset, java on PATH, macOS
                   /usr/libexec/java_home, or a Homebrew OpenJDK is used.
  ANDROID_SDK_ROOT Preferred Android SDK path.
  ANDROID_HOME     Legacy Android SDK path fallback.

The Android SDK can also be declared as sdk.dir in local.properties. Large
native/model inputs must already exist under vendor-cache/bootstrap; prepare
them with scripts/bootstrap.sh.
EOF
}

die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

variant="debug"
run_clean=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --variant)
      [[ $# -ge 2 ]] || die "--variant requires debug or release"
      variant="$2"
      shift 2
      ;;
    --clean)
      run_clean=1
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

case "$variant" in
  debug)
    gradle_task="assembleDebug"
    apk_path="$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk"
    ;;
  release)
    gradle_task="assembleRelease"
    apk_path="$REPO_ROOT/app/build/outputs/apk/release/app-release-unsigned.apk"
    ;;
  *)
    die "unsupported variant '$variant'; expected debug or release"
    ;;
esac

[[ -f "$REPO_ROOT/gradlew" ]] || die "Gradle wrapper is missing: $REPO_ROOT/gradlew"
[[ -f "$REPO_ROOT/vendor-cache/bootstrap/SOURCE.properties" ]] || {
  die "bootstrap inputs are missing; run scripts/bootstrap.sh first"
}
[[ -f "$REPO_ROOT/vendor-cache/bootstrap/jniLibs/arm64-v8a/libonnxruntime.so" ]] || {
  die "libonnxruntime.so is missing from vendor-cache/bootstrap"
}
[[ -f "$REPO_ROOT/vendor-cache/bootstrap/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" ]] || {
  die "libsherpa-onnx-jni.so is missing from vendor-cache/bootstrap"
}

java_exec=""
if [[ -n "${JAVA_HOME:-}" ]]; then
  [[ -x "$JAVA_HOME/bin/java" ]] || die "JAVA_HOME does not contain an executable bin/java: $JAVA_HOME"
  java_exec="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1 && java -version >/dev/null 2>&1; then
  java_exec="$(command -v java)"
else
  detected_java_home=""
  if [[ "$(uname -s)" == "Darwin" ]] && [[ -x /usr/libexec/java_home ]]; then
    detected_java_home="$(/usr/libexec/java_home 2>/dev/null || true)"
  fi

  if [[ -z "$detected_java_home" ]] && command -v brew >/dev/null 2>&1; then
    for formula in openjdk@21 openjdk; do
      brew_prefix="$(brew --prefix "$formula" 2>/dev/null || true)"
      if [[ -n "$brew_prefix" && -x "$brew_prefix/bin/java" ]]; then
        detected_java_home="$brew_prefix"
        break
      fi
    done
  fi

  [[ -n "$detected_java_home" && -x "$detected_java_home/bin/java" ]] || {
    die "no usable JDK found; export JAVA_HOME to a JDK 17 or newer"
  }
  export JAVA_HOME="$detected_java_home"
  java_exec="$JAVA_HOME/bin/java"
fi

java_version_line="$("$java_exec" -version 2>&1 | head -n 1)"
java_major="$(printf '%s\n' "$java_version_line" | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p')"
[[ -n "$java_major" ]] || die "could not determine Java version from: $java_version_line"
[[ "$java_major" -ge 17 ]] || die "JDK 17 or newer is required (found: $java_version_line)"

sdk_dir="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -z "$sdk_dir" && -f "$REPO_ROOT/local.properties" ]]; then
  sdk_dir="$(sed -n 's/^sdk\.dir=//p' "$REPO_ROOT/local.properties" | head -n 1)"
  sdk_dir="${sdk_dir//\\:/:}"
  sdk_dir="${sdk_dir//\\\\/\\}"
fi
[[ -n "$sdk_dir" ]] || {
  die "Android SDK not configured; set ANDROID_SDK_ROOT/ANDROID_HOME or sdk.dir in local.properties"
}
[[ -d "$sdk_dir/platforms/android-34" ]] || {
  die "Android platform 34 is missing under $sdk_dir; install platforms;android-34"
}

export ANDROID_SDK_ROOT="$sdk_dir"

gradle_args=("$gradle_task")
if [[ "$run_clean" -eq 1 ]]; then
  gradle_args=(clean "$gradle_task")
fi

printf 'Building %s with SDK %s\n' "$variant" "$sdk_dir"
(
  cd "$REPO_ROOT"
  bash ./gradlew "${gradle_args[@]}"
)

[[ -f "$apk_path" ]] || die "Gradle succeeded but expected APK is missing: $apk_path"

if command -v shasum >/dev/null 2>&1; then
  apk_sha="$(shasum -a 256 "$apk_path" | awk '{print $1}')"
elif command -v sha256sum >/dev/null 2>&1; then
  apk_sha="$(sha256sum "$apk_path" | awk '{print $1}')"
else
  apk_sha="unavailable (install shasum or sha256sum)"
fi

printf 'APK: %s\n' "$apk_path"
printf 'SHA-256: %s\n' "$apk_sha"
