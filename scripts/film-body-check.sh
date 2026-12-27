#!/usr/bin/env bash
# Isolate every local run, including failed attempts. Never stage generated receipts.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
root="${FILM_BODY_EVIDENCE:-$HOME/.local/state/spektrashot/film-body}"
mkdir -p "$root"
run=$(mktemp -d "$root/$(git rev-parse --short=12 HEAD)-XXXXXXXX")
echo "Local evidence: $run"
export CI_LOCAL_LOG_DIR="$run/logs" CI_LOCAL_ARTIFACT_DIR="$run/artifacts"
git rev-parse HEAD HEAD^{tree} > "$run/source.txt"
git status --porcelain > "$run/status.txt"
if [[ $# -gt 0 ]]; then
  bash ./gradlew "$@" --console=plain 2>&1 | tee "$run/gradle.log"
else
  # The local gate also refreshes tracked release manifests. Run in a disposable checkout.
  bash scripts/ci-local.sh 2>&1 | tee "$run/gates.log"
fi
