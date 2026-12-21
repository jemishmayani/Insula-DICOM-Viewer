#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Signs the checksum list that the in-app updater trusts, or checks that a release can go out unsigned.
#
#   .github/sign-checksums.sh FILE              signs FILE with the private key (PEM) in $SIGNING_KEY, writing FILE.sig
#   .github/sign-checksums.sh --check-unpinned  succeeds only while the app pins no update-signing key
#
# The public keys the app trusts are listed in core/src/com/insula/dicomviewer/Updates.java (UPDATE_KEYS).
# Once one is there, the updater installs nothing without a valid signature. See docs/UPDATE_SIGNING.md.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC="$ROOT/core/src/com/insula/dicomviewer/Updates.java"
PINNED=$(sed -n '/update-keys-begin/,/update-keys-end/p' "$SRC" | grep -o '"[0-9a-fA-F]\{100,\}"' | tr -d '"' | tr 'A-F' 'a-f' || true)

if [ "${1:-}" = "--check-unpinned" ]; then
  if [ -n "$PINNED" ]; then
    echo "Updates.java pins an update-signing key, but INSULA_UPDATE_SIGNING_KEY isn't set, so this release can't be signed"
    echo "and the app will refuse to install it. Add the secret (docs/UPDATE_SIGNING.md) and re-run this job."
    exit 1
  fi
  echo "No update-signing key is set up yet: the updater checks the release's unsigned SHA256SUMS lists."
  exit 0
fi

FILE=${1:?usage: sign-checksums.sh FILE | --check-unpinned}
[ -f "$FILE" ] || { echo "No file $FILE"; exit 1; }
[ -n "${SIGNING_KEY:-}" ] || { echo "SIGNING_KEY is empty"; exit 1; }
KEY=$(mktemp); PUB=$(mktemp)
trap 'rm -f "$KEY" "$PUB"' EXIT
printf '%s\n' "$SIGNING_KEY" > "$KEY"
openssl pkey -in "$KEY" -noout -text_pub 2>/dev/null | grep -q -e prime256v1 -e P-256 \
  || { echo "INSULA_UPDATE_SIGNING_KEY must be an EC P-256 private key in PEM form (make one with .github/make-update-key.sh)."; exit 1; }
openssl pkey -in "$KEY" -pubout -out "$PUB"
HEX=$(openssl pkey -pubin -in "$PUB" -outform DER | od -An -v -tx1 | tr -d ' \n')
if [ -z "$PINNED" ]; then
  echo "Warning: Updates.java pins no key yet, so the app ignores this signature until the public key is added there."
elif ! grep -qx "$HEX" <<<"$PINNED"; then
  echo "The key in INSULA_UPDATE_SIGNING_KEY isn't one of the keys pinned in Updates.java, so the app would refuse"
  echo "this release. Its public key is: $HEX"
  exit 1
fi
# The list names its version (from the tag), so the app can refuse an older signed list put up under a newer tag.
VER=${RELEASE_VERSION:-${GITHUB_REF_NAME:-}}
VER=${VER#v}
if [ -n "$VER" ] && ! grep -q '^# Insula version ' "$FILE"; then
  { echo "# Insula version $VER"; cat "$FILE"; } > "$FILE.tmp" && mv "$FILE.tmp" "$FILE"
fi
grep -q '^# Insula version ' "$FILE" || { echo "No version for $FILE: set RELEASE_VERSION or run on a tag."; exit 1; }
openssl dgst -sha256 -sign "$KEY" -out "$FILE.sig" "$FILE"
openssl dgst -sha256 -verify "$PUB" -signature "$FILE.sig" "$FILE"
echo "Signed $FILE with key $HEX"
