#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C

usage() {
  cat <<'EOF'
Analyze a completed Reading TTS soak evidence bundle.

Usage:
  scripts/analyze-soak.sh CAPTURE_DIR [--output FILE]

The summary is emitted as deterministic key=value lines. With --output it is
also written atomically to FILE. The command fails if the capture marker or any
required artifact/sample is missing or malformed.
EOF
}

die() {
  printf 'analyze-soak: error: %s\n' "$*" >&2
  exit 1
}

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
  usage
  exit 0
fi

[[ $# -ge 1 ]] || {
  usage >&2
  exit 1
}

capture_dir="$1"
shift
output_file=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --output)
      [[ $# -ge 2 ]] || die "--output requires a path"
      output_file="$2"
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

[[ -d "$capture_dir" ]] || die "capture directory not found: $capture_dir"
for required in \
  COMPLETE metadata.env adb-version.txt device-properties.txt \
  default-engine.txt package-state.txt samples.tsv; do
  [[ -s "$capture_dir/$required" ]] || die "incomplete capture: missing or empty $required"
done
[[ -f "$capture_dir/logs.txt" ]] || die "incomplete capture: missing logs.txt"

for key in format package started_at_utc duration_seconds interval_seconds serial default_synth; do
  grep -q "^${key}=" "$capture_dir/metadata.env" || {
    die "incomplete metadata.env: missing $key"
  }
done
grep -q '^format=reading-tts-soak-v1$' "$capture_dir/metadata.env" || {
  die "unsupported or malformed capture format"
}

expected_header=$'sample_index\ttimestamp_utc\tepoch\tpid\tpss_kb\trss_kb\tstatus\tmeminfo_file'
actual_header="$(head -n 1 "$capture_dir/samples.tsv")"
[[ "$actual_header" == "$expected_header" ]] || die "samples.tsv has an unexpected header"

sample_count="$(awk -F '\t' 'NR > 1 && NF {count++} END {print count+0}' "$capture_dir/samples.tsv")"
[[ "$sample_count" -gt 0 ]] || die "samples.tsv contains no samples"

while IFS=$'\t' read -r index timestamp epoch pid pss rss status meminfo_relative extra; do
  [[ "$index" == "sample_index" ]] && continue
  [[ -z "$extra" ]] || die "malformed samples.tsv row $index: too many columns"
  case "$index" in ''|*[!0-9]*) die "malformed sample index: ${index:-empty}" ;; esac
  case "$epoch" in ''|*[!0-9]*) die "malformed epoch at sample $index" ;; esac
  [[ "$status" == "running" || "$status" == "not_running" ]] || {
    die "malformed status at sample $index: $status"
  }
  [[ -n "$meminfo_relative" && -f "$capture_dir/$meminfo_relative" ]] || {
    die "incomplete capture: missing meminfo artifact for sample $index"
  }
  if [[ "$status" == "running" ]]; then
    case "$pid" in ''|*[!0-9]*) die "running sample $index has invalid pid" ;; esac
    case "$pss" in ''|*[!0-9]*) die "running sample $index has invalid PSS" ;; esac
    case "$rss" in ''|*[!0-9]*) die "running sample $index has invalid RSS" ;; esac
  fi
done < "$capture_dir/samples.tsv"

temporary_dir="$(mktemp -d "${TMPDIR:-/tmp}/reading-tts-soak-analysis.XXXXXX")"
cleanup() {
  rm -rf -- "$temporary_dir"
}
trap cleanup EXIT

memory_summary="$temporary_dir/memory.txt"
awk -F '\t' '
  NR == 1 { next }
  {
    samples++
    if ($4 ~ /^[0-9]+$/) {
      pid = $4
      if (!(pid in seenPid)) {
        seenPid[pid] = 1
        distinctPids++
        pidValues = pidValues (pidValues == "" ? "" : ",") pid
      }
      if (lastPid != "" && pid != lastPid) pidTransitions++
      lastPid = pid
    }
    if ($5 ~ /^[0-9]+$/ && $6 ~ /^[0-9]+$/) {
      pss = $5 + 0
      rss = $6 + 0
      if (memorySamples == 0) {
        firstPss = minPss = maxPss = pss
        firstRss = minRss = maxRss = rss
      }
      lastPss = pss
      lastRss = rss
      if (pss < minPss) minPss = pss
      if (pss > maxPss) maxPss = pss
      if (rss < minRss) minRss = rss
      if (rss > maxRss) maxRss = rss
      memorySamples++
    }
  }
  END {
    print "samples_total=" samples+0
    print "memory_samples=" memorySamples+0
    if (memorySamples > 0) {
      print "pss_kb_first=" firstPss
      print "pss_kb_last=" lastPss
      print "pss_kb_min=" minPss
      print "pss_kb_max=" maxPss
      print "pss_kb_delta=" lastPss-firstPss
      print "rss_kb_first=" firstRss
      print "rss_kb_last=" lastRss
      print "rss_kb_min=" minRss
      print "rss_kb_max=" maxRss
      print "rss_kb_delta=" lastRss-firstRss
    } else {
      print "pss_kb_first=NA"
      print "pss_kb_last=NA"
      print "pss_kb_min=NA"
      print "pss_kb_max=NA"
      print "pss_kb_delta=NA"
      print "rss_kb_first=NA"
      print "rss_kb_last=NA"
      print "rss_kb_min=NA"
      print "rss_kb_max=NA"
      print "rss_kb_delta=NA"
    }
    print "distinct_pid_count=" distinctPids+0
    print "pid_values=" (pidValues == "" ? "NA" : pidValues)
    print "pid_transitions=" pidTransitions+0
    print "restart_count=" pidTransitions+0
  }
' "$capture_dir/samples.tsv" > "$memory_summary"

if grep -q 'component=reading_tts event=' "$capture_dir/logs.txt"; then
  completed_count="$(grep -Ec 'component=reading_tts event=completed ' "$capture_dir/logs.txt" || true)"
  cancelled_count="$(grep -Ec 'component=reading_tts event=cancelled ' "$capture_dir/logs.txt" || true)"
  failed_count="$(grep -Ec 'component=reading_tts event=failed ' "$capture_dir/logs.txt" || true)"
else
  completed_count="$(grep -Ec 'Streaming synthesis completed:' "$capture_dir/logs.txt" || true)"
  cancelled_count="$(grep -Ec 'Streaming synthesis cancelled:|Streaming synthesis stopped by client:' "$capture_dir/logs.txt" || true)"
  failed_count="$(grep -Ec 'Synthesis failed:|Streaming output rejected:' "$capture_dir/logs.txt" || true)"
fi

ttfa_values="$temporary_dir/ttfa.txt"
awk '
  {
    line = $0
    while (match(line, /(ttfa_ms|ttfaMs)=[0-9]+/)) {
      token = substr(line, RSTART, RLENGTH)
      sub(/^[^=]+=/, "", token)
      value = token
      print value
      line = substr(line, RSTART + RLENGTH)
    }
  }
' "$capture_dir/logs.txt" | sort -n > "$ttfa_values"

ttfa_count="$(awk 'NF {count++} END {print count+0}' "$ttfa_values")"
if [[ "$ttfa_count" -gt 0 ]]; then
  p50_rank=$(((ttfa_count * 50 + 99) / 100))
  p95_rank=$(((ttfa_count * 95 + 99) / 100))
  ttfa_p50="$(sed -n "${p50_rank}p" "$ttfa_values")"
  ttfa_p95="$(sed -n "${p95_rank}p" "$ttfa_values")"
  ttfa_max="$(tail -n 1 "$ttfa_values")"
else
  ttfa_p50="NA"
  ttfa_p95="NA"
  ttfa_max="NA"
fi

summary="$temporary_dir/summary.txt"
{
  printf 'format=reading-tts-soak-summary-v1\n'
  sed -n 's/^started_at_utc=/capture_started_at_utc=/p' "$capture_dir/metadata.env"
  sed -n 's/^duration_seconds=/capture_duration_seconds=/p' "$capture_dir/metadata.env"
  sed -n 's/^interval_seconds=/capture_interval_seconds=/p' "$capture_dir/metadata.env"
  sed -n 's/^serial=/device_serial=/p' "$capture_dir/metadata.env"
  sed -n 's/^default_synth=/default_synth=/p' "$capture_dir/metadata.env"
  cat "$memory_summary"
  printf 'completed=%s\n' "$completed_count"
  printf 'cancelled=%s\n' "$cancelled_count"
  printf 'failed=%s\n' "$failed_count"
  printf 'ttfa_samples=%s\n' "$ttfa_count"
  printf 'ttfa_ms_p50=%s\n' "$ttfa_p50"
  printf 'ttfa_ms_p95=%s\n' "$ttfa_p95"
  printf 'ttfa_ms_max=%s\n' "$ttfa_max"
} > "$summary"

cat "$summary"
if [[ -n "$output_file" ]]; then
  output_parent="$(dirname -- "$output_file")"
  mkdir -p -- "$output_parent"
  output_tmp="$(mktemp "$output_parent/.soak-summary.XXXXXX")"
  cp -- "$summary" "$output_tmp"
  mv -- "$output_tmp" "$output_file"
fi
