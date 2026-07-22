#!/usr/bin/env bash

set -euo pipefail

readonly SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
readonly APK_FILENAME="sherpa-onnx-1.13.4-arm64-v8a-spa-tts-engine-sherpa-onnx-supertonic-3-tts-int8-2026-05-11.apk"
readonly APK_URL="https://huggingface.co/csukuangfj2/sherpa-onnx-apk/resolve/main/tts-engine-new/1.13.4/$APK_FILENAME"
readonly APK_SHA256="abca725448addf96deeb2a3fb60648375ee572c9a067e6bc8c58a82c2969891e"
readonly APK_SIZE_BYTES="141933562"

cache_dir="$PROJECT_ROOT/vendor-cache/apk"
output_dir="$PROJECT_ROOT/vendor-cache/bootstrap"
source_apk=""
download=false
force=false
verify_only=false
stage_dir=""
backup_dir=""

usage() {
  cat <<'USAGE'
Usage: scripts/bootstrap.sh [options]

Verify the pinned official Sherpa-ONNX APK, then extract the arm64 native
libraries and Supertonic 3 model assets used by the Android build.

Options:
  --apk PATH          Use an existing APK without copying or modifying it.
  --cache-dir PATH    APK cache directory (default: vendor-cache/apk).
  --output-dir PATH   Generated output root (default: vendor-cache/bootstrap).
  --download          Explicitly download the pinned APK when it is not cached.
  --verify-only       Verify the APK and every required entry; extract nothing.
  --force             Atomically replace an existing output directory.
  -h, --help          Show this help.

Downloads are never implicit. Large APK/model/native artifacts remain under
gitignored vendor-cache/ unless --output-dir selects another location.
USAGE
}

die() {
  printf 'bootstrap: error: %s\n' "$*" >&2
  exit 1
}

note() {
  printf 'bootstrap: %s\n' "$*"
}

require_command() {
  command -v "$1" >/dev/null 2>&1 || die "required command not found: $1"
}

sha256_file() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  elif command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    die "SHA-256 tool not found; install shasum or sha256sum"
  fi
}

file_size() {
  wc -c < "$1" | tr -d '[:space:]'
}

verify_file() {
  local file="$1"
  local expected_size="$2"
  local expected_sha="$3"
  local label="$4"
  local actual_size actual_sha

  actual_size="$(file_size "$file")"
  [[ "$actual_size" == "$expected_size" ]] ||
    die "$label size mismatch: expected $expected_size bytes, got $actual_size"

  actual_sha="$(sha256_file "$file")"
  [[ "$actual_sha" == "$expected_sha" ]] ||
    die "$label SHA-256 mismatch: expected $expected_sha, got $actual_sha"

  printf 'verified  %s  %s  %s bytes\n' "$expected_sha" "$label" "$expected_size"
}

safe_output_path() {
  local path="$1"
  [[ -n "$path" && "$path" != "/" && "$path" != "$PROJECT_ROOT" ]] ||
    die "refusing unsafe output directory: ${path:-<empty>}"

  # Replacing an output directory is the only destructive operation in this
  # script. Inside the repository, constrain it to the generated vendor cache
  # so a typo such as `--output-dir app` cannot move or replace source files.
  case "$path/" in
    "$PROJECT_ROOT/"*)
      case "$path/" in
        "$PROJECT_ROOT/vendor-cache/"*) ;;
        *) die "repository output must stay under $PROJECT_ROOT/vendor-cache" ;;
      esac
      ;;
  esac
}

normalize_output_path() {
  local path="$1"
  local parent base canonical_parent

  base="$(basename -- "$path")"
  [[ "$base" != "." && "$base" != ".." && "$base" != "/" ]] ||
    die "refusing unsafe output directory: $path"

  parent="$(dirname -- "$path")"
  mkdir -p -- "$parent"
  canonical_parent="$(CDPATH= cd -- "$parent" && pwd -P)"
  printf '%s/%s\n' "$canonical_parent" "$base"
}

cleanup() {
  local status=$?

  if [[ -n "$stage_dir" && -d "$stage_dir" ]]; then
    rm -rf -- "$stage_dir"
  fi

  if [[ $status -ne 0 && -n "$backup_dir" && -d "$backup_dir" && ! -e "$output_dir" ]]; then
    mv -- "$backup_dir" "$output_dir"
    note "restored previous output after failure"
  fi

  exit "$status"
}

trap cleanup EXIT

while [[ $# -gt 0 ]]; do
  case "$1" in
    --apk)
      [[ $# -ge 2 ]] || die "--apk requires a path"
      source_apk="$2"
      shift 2
      ;;
    --cache-dir)
      [[ $# -ge 2 ]] || die "--cache-dir requires a path"
      cache_dir="$2"
      shift 2
      ;;
    --output-dir)
      [[ $# -ge 2 ]] || die "--output-dir requires a path"
      output_dir="$2"
      shift 2
      ;;
    --download)
      download=true
      shift
      ;;
    --verify-only)
      verify_only=true
      shift
      ;;
    --force)
      force=true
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

require_command unzip
require_command awk
require_command wc
require_command mktemp

output_dir="$(normalize_output_path "$output_dir")"
safe_output_path "$output_dir"

if [[ -z "$source_apk" ]]; then
  source_apk="$cache_dir/$APK_FILENAME"
  if [[ ! -f "$source_apk" ]]; then
    if [[ "$download" != true ]]; then
      die "pinned APK is not cached at $source_apk; pass --apk PATH or explicitly allow --download"
    fi

    require_command curl
    mkdir -p -- "$cache_dir"
    download_tmp="$source_apk.download.$$"
    note "downloading pinned APK to cache (141,933,562 bytes)"
    if ! curl -fL --retry 3 --continue-at - --output "$download_tmp" "$APK_URL"; then
      rm -f -- "$download_tmp"
      die "download failed: $APK_URL"
    fi
    verify_file "$download_tmp" "$APK_SIZE_BYTES" "$APK_SHA256" "$APK_FILENAME"
    mv -- "$download_tmp" "$source_apk"
  fi
elif [[ "$download" == true ]]; then
  die "--apk and --download are mutually exclusive"
fi

[[ -f "$source_apk" ]] || die "APK not found: $source_apk"
verify_file "$source_apk" "$APK_SIZE_BYTES" "$APK_SHA256" "$APK_FILENAME"

# source|destination|size|sha256
readonly REQUIRED_ENTRIES=$(cat <<'ENTRIES'
lib/arm64-v8a/libonnxruntime.so|jniLibs/arm64-v8a/libonnxruntime.so|21688920|994848008526a934dfb579ac773b00e5867929234852b061005d45aacaee9533
lib/arm64-v8a/libsherpa-onnx-jni.so|jniLibs/arm64-v8a/libsherpa-onnx-jni.so|4710728|a79ff75fbe1c3813cc239037b458a7828298a90a5b77f5314056508eefdf72bc
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/LICENSE|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/LICENSE|1070|0dfe0d0ba84416fe3879d9a34f4909d8d0137c78d1e95834177b0414ac096fa2
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/README.md|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/README.md|19518|a96c347945f7c8bc1673bea3525b1ac8d36fdde556e1e0a6a186052429caf863
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/duration_predictor.int8.onnx|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/duration_predictor.int8.onnx|3700147|c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/text_encoder.int8.onnx|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/text_encoder.int8.onnx|36416150|c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/tts.json|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/tts.json|8253|42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/unicode_indexer.bin|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/unicode_indexer.bin|262144|8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/vector_estimator.int8.onnx|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/vector_estimator.int8.onnx|78400833|20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/vocoder.int8.onnx|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/vocoder.int8.onnx|25991073|e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152
assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/voice.bin|assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/voice.bin|517168|67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8
ENTRIES
)

verify_entry_stream() {
  local source="$1"
  local expected_size="$2"
  local expected_sha="$3"
  local tmp_file

  tmp_file="$(mktemp "${TMPDIR:-/tmp}/reading-tts-entry.XXXXXX")"
  if ! unzip -p "$source_apk" "$source" > "$tmp_file"; then
    rm -f -- "$tmp_file"
    die "APK entry missing or unreadable: $source"
  fi
  verify_file "$tmp_file" "$expected_size" "$expected_sha" "$source"
  rm -f -- "$tmp_file"
}

if [[ "$verify_only" == true ]]; then
  while IFS='|' read -r source destination size sha; do
    verify_entry_stream "$source" "$size" "$sha"
  done <<< "$REQUIRED_ENTRIES"
  note "verification complete; no files extracted"
  exit 0
fi

if [[ -e "$output_dir" && "$force" != true ]]; then
  die "output already exists: $output_dir (pass --force to replace it atomically)"
fi

output_parent="$(dirname -- "$output_dir")"
mkdir -p -- "$output_parent"
stage_dir="$(mktemp -d "$output_parent/.bootstrap.XXXXXX")"

while IFS='|' read -r source destination size sha; do
  target="$stage_dir/$destination"
  mkdir -p -- "$(dirname -- "$target")"
  if ! unzip -p "$source_apk" "$source" > "$target"; then
    die "APK entry missing or unreadable: $source"
  fi
  verify_file "$target" "$size" "$sha" "$destination"
done <<< "$REQUIRED_ENTRIES"

{
  printf 'source_apk=%s\n' "$APK_FILENAME"
  printf 'source_sha256=%s\n' "$APK_SHA256"
  printf 'upstream_tag=%s\n' 'v1.13.4'
  printf 'upstream_commit=%s\n' '142807252687d81b40d6315f23470a1512a00de3'
} > "$stage_dir/SOURCE.properties"

: > "$stage_dir/EXTRACTED_FILES.sha256"
while IFS='|' read -r source destination size sha; do
  printf '%s  %s\n' "$sha" "$destination" >> "$stage_dir/EXTRACTED_FILES.sha256"
done <<< "$REQUIRED_ENTRIES"

if [[ -e "$output_dir" ]]; then
  backup_dir="$output_dir.previous.$$"
  mv -- "$output_dir" "$backup_dir"
fi

mv -- "$stage_dir" "$output_dir"
stage_dir=""

if [[ -n "$backup_dir" && -d "$backup_dir" ]]; then
  rm -rf -- "$backup_dir"
  backup_dir=""
fi

note "extracted verified artifacts to $output_dir"
note "Gradle input roots: $output_dir/jniLibs and $output_dir/assets"
