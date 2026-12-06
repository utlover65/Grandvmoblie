#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/vendor/cloudflared"
if [[ -d "$DEST/.git" ]]; then
  echo "Cloudflare source already exists at $DEST"
  exit 0
fi
command -v git >/dev/null || { echo "git is required" >&2; exit 2; }
command -v curl >/dev/null || { echo "curl is required" >&2; exit 2; }
TAG="$(curl -fsSL https://api.github.com/repos/cloudflare/cloudflared/releases/latest | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"])')"
test -n "$TAG"
mkdir -p "$(dirname "$DEST")"
git clone --depth 1 --branch "$TAG" https://github.com/cloudflare/cloudflared.git "$DEST"
echo "Checked out cloudflared $TAG at $DEST"
