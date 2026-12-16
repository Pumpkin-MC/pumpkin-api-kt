#!/usr/bin/env bash
# Fails when the pinned v0.2 WIT differs from the v0.2 WIT of the Pumpkin revision used for live tests.
#
# A component whose WIT differs from the host's fails at load time with an opaque link error, so
# this check turns that into an immediate, explained failure before any server is built or started.
set -euo pipefail

host_wit="${1:?usage: check-host-wit.sh <crates/pumpkin-plugin-wit/v0.2 from a Pumpkin checkout>}"
pinned_wit="$(cd "$(dirname "$0")/../.." && pwd)/wit/v0.2"

if [ ! -d "$host_wit" ]; then
  echo "::error title=Host WIT not found::$host_wit does not exist in the Pumpkin checkout."
  exit 2
fi

differences="$(mktemp)"
trap 'rm -f "$differences"' EXIT
if diff -ru "$pinned_wit" "$host_wit" > "$differences"; then
  echo "The pinned wit/v0.2 matches the Pumpkin host's v0.2 WIT."
  exit 0
fi

echo "::error title=Pumpkin host WIT differs from the pinned WIT::The live Wasm tests would fail to load the plugin. Update the wit submodule and pumpkinHostRevision in gradle/tool-versions.properties together, so they describe the same contract."
echo "Files that differ:"
diff -rq "$pinned_wit" "$host_wit" || true
echo
echo "First lines of the difference (pinned wit/v0.2 on the left, Pumpkin host on the right):"
head -n 60 "$differences"
exit 1
