#!/usr/bin/env bash
# Turns the Kover XML reports into shields.io endpoint badges (one JSON file per module plus the merged total).
# Usage: .github/scripts/coverage-badges.sh <output dir>
set -euo pipefail

out="${1:?usage: coverage-badges.sh <output dir>}"
mkdir -p "$out"

badge() {
  local name="$1" label="$2" report="$3"
  local counter missed covered
  counter=$(grep -o '<counter type="LINE"[^>]*>' "$report" | tail -n 1)
  missed=$(sed -E 's/.*missed="([0-9]+)".*/\1/' <<<"$counter")
  covered=$(sed -E 's/.*covered="([0-9]+)".*/\1/' <<<"$counter")
  awk -v label="$label" -v missed="$missed" -v covered="$covered" 'BEGIN {
    total = missed + covered
    pct = total == 0 ? 0 : 100 * covered / total
    color = pct >= 90 ? "brightgreen" : pct >= 75 ? "green" : pct >= 60 ? "yellowgreen" : pct >= 40 ? "yellow" : pct >= 20 ? "orange" : "red"
    printf "{\"schemaVersion\":1,\"label\":\"%s\",\"message\":\"%.1f%%\",\"color\":\"%s\",\"cacheSeconds\":3600}\n", label, pct, color
  }' >"$out/$name.json"
  echo "$name: $(cat "$out/$name.json")"
}

badge total "coverage" build/reports/kover/report.xml
for module in app desktop cli common commonsui; do
  badge "$module" "$module coverage" "$module/build/reports/kover/report.xml"
done
