# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""A hospital sign-in server (OAuth 2.0 / OpenID Connect with PKCE) and a DICOMweb server that only answers with its
access tokens, for OAuthTest. Usage: mock_oauth.py <folder with ca.pem, server.pem, server.key, other.pem, other.key>

  8701  http   sign-in + DICOMweb
  8702  https  sign-in + DICOMweb, certificate from the test CA, client certificate required
  8703  https  DICOMweb with a certificate for another name (pacs.example.org)

Clients: insula-test (normal), insula-short (tokens that expire at once), insula-deny (the user refuses).
Test hooks: POST /test/expire-access (forget every access token), /test/revoke (forget every refresh token),
GET /test/stats (counters as JSON)."""
import base64, hashlib, json, os, secrets, ssl, sys, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, urlencode

certs = sys.argv[1]
lock = threading.Lock()
codes, access, refresh = {}, set(), set()
stats = {"token_code": 0, "token_refresh": 0, "refused_refresh": 0, "dicomweb_ok": 0, "dicomweb_401": 0}
CLIENTS = {"insula-test": 3600, "insula-short": 2, "insula-deny": 3600}
STUDY = [{"0020000D": {"vr": "UI", "Value": ["1.2.826.0.1.3680043.8.498.1"]},
          "00100010": {"vr": "PN", "Value": [{"Alphabetic": "OAUTH^TEST"}]},
          "00080061": {"vr": "CS", "Value": ["CT"]}}]


def b64url(b): return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def id_token():
    head = b64url(json.dumps({"alg": "none"}).encode())
    body = b64url(json.dumps({"sub": "u-1", "preferred_username": "dr.mehta"}).encode())
    return head + "." + body + "."


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def base(self):
        return ("https" if isinstance(self.connection, ssl.SSLSocket) else "http") + "://127.0.0.1:" + str(self.server.server_port)

    def send(self, code, body, ctype="application/json", extra=None):
        b = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if u.path == "/.well-known/openid-configuration":
            b = self.base()
            return self.send(200, {"issuer": b, "authorization_endpoint": b + "/authorize", "token_endpoint": b + "/token"})
        if u.path == "/authorize":
            client, redirect, state = q.get("client_id"), q.get("redirect_uri", ""), q.get("state", "")
            if client not in CLIENTS or q.get("response_type") != "code" or q.get("code_challenge_method") != "S256" \
                    or not q.get("code_challenge") or not q.get("scope"):
                return self.send(400, b"bad authorize request", "text/plain")
            if not (redirect.startswith("http://127.0.0.1:") or redirect == "com.insula.dicomviewer:/oauth2redirect"):
                return self.send(400, b"redirect not registered", "text/plain")
            if client == "insula-deny":
                loc = redirect + "?" + urlencode({"error": "access_denied", "error_description": "The user said no", "state": state})
            else:
                code = secrets.token_urlsafe(16)
                with lock: codes[code] = (q["code_challenge"], redirect, client)
                loc = redirect + "?" + urlencode({"code": code, "state": state})
            return self.send(302, b"", "text/plain", {"Location": loc})
        if u.path == "/test/stats":
            with lock: return self.send(200, stats)
        if u.path.startswith("/dicom-web/studies"):
            auth = self.headers.get("Authorization", "")
            with lock:
                ok = auth.startswith("Bearer ") and auth[7:] in access
                stats["dicomweb_ok" if ok else "dicomweb_401"] += 1
            if not ok: return self.send(401, {"error": "invalid_token"}, extra={"WWW-Authenticate": 'Bearer error="invalid_token"'})
            return self.send(200, STUDY, "application/dicom+json")
        self.send(404, b"not found", "text/plain")

    def do_POST(self):
        u = urlparse(self.path)
        n = int(self.headers.get("Content-Length", "0"))
        f = {k: v[0] for k, v in parse_qs(self.rfile.read(n).decode()).items()}
        if u.path == "/test/expire-access":
            with lock: access.clear()
            return self.send(200, {})
        if u.path == "/test/revoke":
            with lock: refresh.clear()
            return self.send(200, {})
        if u.path != "/token": return self.send(404, b"not found", "text/plain")
        client = f.get("client_id")
        if client not in CLIENTS: return self.send(401, {"error": "invalid_client"})
        g = f.get("grant_type")
        with lock:
            if g == "authorization_code":
                c = codes.pop(f.get("code", ""), None)
                if c is None: return self.send(400, {"error": "invalid_grant", "error_description": "unknown code"})
                challenge, redirect, cclient = c
                verifier = f.get("code_verifier", "")
                if b64url(hashlib.sha256(verifier.encode()).digest()) != challenge:
                    return self.send(400, {"error": "invalid_grant", "error_description": "PKCE check failed"})
                if redirect != f.get("redirect_uri") or cclient != client:
                    return self.send(400, {"error": "invalid_grant", "error_description": "redirect or client mismatch"})
                stats["token_code"] += 1
            elif g == "refresh_token":
                rt = f.get("refresh_token", "")
                if rt not in refresh:
                    stats["refused_refresh"] += 1
                    return self.send(400, {"error": "invalid_grant", "error_description": "refresh token not valid"})
                refresh.discard(rt)   # rotation: each refresh token works once
                stats["token_refresh"] += 1
            else:
                return self.send(400, {"error": "unsupported_grant_type"})
            at, rt = "at-" + secrets.token_urlsafe(12), "rt-" + secrets.token_urlsafe(12)
            access.add(at); refresh.add(rt)
        out = {"access_token": at, "token_type": "Bearer", "expires_in": CLIENTS[client], "refresh_token": rt}
        if g == "authorization_code": out["id_token"] = id_token()
        self.send(200, out, extra={"Cache-Control": "no-store"})


def serve(port, cert=None, key=None, need_client=False):
    s = ThreadingHTTPServer(("127.0.0.1", port), H)
    if cert:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert, key)
        if need_client:
            ctx.verify_mode = ssl.CERT_REQUIRED
            ctx.load_verify_locations(os.path.join(certs, "ca.pem"))
        s.socket = ctx.wrap_socket(s.socket, server_side=True)
    threading.Thread(target=s.serve_forever, daemon=True).start()


serve(8701)
serve(8702, os.path.join(certs, "server.pem"), os.path.join(certs, "server.key"), need_client=True)
serve(8703, os.path.join(certs, "other.pem"), os.path.join(certs, "other.key"))
print("up", flush=True)
threading.Event().wait()
