#!/usr/bin/env bash
# Syncs the single-source-of-truth Orbitals floating-orb stage (dist/orb-stage.html)
# from a local kvnloo/orbitals checkout into z0live/app/assets/orb-stage.html.
set -euo pipefail
ORBITALS_DIR="${1:-/Users/kvn/workspace/repos/orbitals}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ORBITALS_DIR/dist/orb-stage.html"
DST="$ROOT/z0live/app/assets/orb-stage.html"
if [ ! -f "$SRC" ]; then
    (cd "$ORBITALS_DIR" && npm run build)
fi
cp "$SRC" "$DST"
ls -lh "$DST"
