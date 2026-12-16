#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Makes the key that signs release checksums for the in-app updater (free: no certificate authority involved).
# Run it once on your own computer, then follow docs/UPDATE_SIGNING.md. Never commit the private key.
#
#   .github/make-update-key.sh [FILE]      default FILE: insula-update-signing-key.pem in the current folder
set -euo pipefail
OUT=${1:-insula-update-signing-key.pem}
[ -e "$OUT" ] && { echo "$OUT already exists; not overwriting it."; exit 1; }
umask 077
openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -out "$OUT"
HEX=$(openssl pkey -in "$OUT" -pubout -outform DER | od -An -v -tx1 | tr -d ' \n')
cat <<MSG
Private key written to $OUT. Keep a backup somewhere safe and offline; never commit it.

1. Add it as a repository secret named INSULA_UPDATE_SIGNING_KEY (paste the whole file, including the BEGIN and END lines).
2. Add this line to UPDATE_KEYS in core/src/com/insula/dicomviewer/Updates.java, between the two markers:

        "$HEX",

MSG
