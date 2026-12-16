#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Makes throwaway certificates for the TLS and sign-in tests: a test CA, a server certificate (localhost, 127.0.0.1),
# a client certificate (also usable as a server: C-MOVE over TLS), one for another name, and one from another CA.
# Usage: make_tls_certs.sh <folder>. Needs openssl. PKCS#12 password: p12pass.
set -euo pipefail
D=$1; rm -rf "$D"; mkdir -p "$D"; cd "$D"
q() { openssl "$@" 2>/dev/null; }
q req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.pem -days 30 -subj "/CN=Insula Test Hospital CA" \
  -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign"
q req -x509 -newkey rsa:2048 -nodes -keyout otherca.key -out otherca.pem -days 30 -subj "/CN=Some Other CA" \
  -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign"
leaf() {  # leaf <name> <CN> <subjectAltName> <ca>
  q req -newkey rsa:2048 -nodes -keyout "$1.key" -out "$1.csr" -subj "/CN=$2"
  printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth,clientAuth\nbasicConstraints=CA:FALSE\n' "$3" > "$1.ext"
  q x509 -req -in "$1.csr" -CA "$4.pem" -CAkey "$4.key" -CAcreateserial -out "$1.pem" -days 30 -extfile "$1.ext"
  q pkcs12 -export -in "$1.pem" -inkey "$1.key" -certfile "$4.pem" -name "$1" -out "$1.p12" -passout pass:p12pass
  rm -f "$1.csr" "$1.ext"
}
leaf server "MOCKPACS" "DNS:localhost,IP:127.0.0.1" ca
leaf client "INSULA" "DNS:localhost,IP:127.0.0.1" ca
leaf other "pacs.example.org" "DNS:pacs.example.org" ca
leaf stranger "INSULA" "DNS:localhost,IP:127.0.0.1" otherca
openssl x509 -in ca.pem -outform DER -out ca.der
echo "certificates in $D"
