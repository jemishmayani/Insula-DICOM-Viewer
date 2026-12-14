# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Mock PACS for sending (STOW-RS) and for error handling.
8711: STOW-RS that parses each part with pydicom; refuses SOP Instance UIDs ending in .999 (FailedSOPSequence).
      GET /stored lists what it kept. Requires Basic auth user/pass.
8712: answers 401 to everything.  8713: 403.  8714: 405 on POST (no STOW-RS).  8715: never answers (timeout).
8716: 406 to every Accept.  8717: 500.  8718: returns a truncated multipart body for WADO-RS."""
import http.server, json, threading, io, base64, time, re, warnings
warnings.filterwarnings("ignore")
import pydicom

STORED = []

def parts(body, ctype):
    m = re.search(r'boundary="?([^";]+)"?', ctype)
    b = ('--' + m.group(1)).encode()
    out = []
    for chunk in body.split(b)[1:]:
        if chunk.startswith(b'--'): break
        head, _, data = chunk.partition(b'\r\n\r\n')
        out.append(data[:-2] if data.endswith(b'\r\n') else data)
    return out

class Stow(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def auth(self):
        tok = 'Basic ' + base64.b64encode(b'user:pass').decode()
        if self.headers.get('Authorization') != tok:
            self.send_response(401); self.send_header('Content-Length', '0'); self.end_headers(); return False
        return True
    def do_POST(self):
        n = int(self.headers.get('Content-Length', '0')); body = self.rfile.read(n)
        if not self.auth(): return
        if self.path.rstrip('/') != '/dicom-web/studies':
            self.send_response(404); self.send_header('Content-Length', '0'); self.end_headers(); return
        ok, bad = [], []
        for p in parts(body, self.headers.get('Content-Type', '')):
            try:
                d = pydicom.dcmread(io.BytesIO(p), force=True)
                uid = str(d.SOPInstanceUID)
                if uid.endswith('.999'): bad.append(uid)
                else: ok.append(uid); STORED.append(uid)
            except Exception: bad.append('?')
        res = {}
        if ok: res['00081199'] = {'vr': 'SQ', 'Value': [{'00081155': {'vr': 'UI', 'Value': [u]}} for u in ok]}
        if bad: res['00081198'] = {'vr': 'SQ', 'Value': [{'00081155': {'vr': 'UI', 'Value': [u]}, '00081197': {'vr': 'US', 'Value': [0xA700]}} for u in bad]}
        b = json.dumps(res).encode()
        self.send_response(200 if not bad else (202 if ok else 409))
        self.send_header('Content-Type', 'application/dicom+json'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        if self.path == '/stored':
            b = json.dumps(STORED).encode(); self.send_response(200); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b); return
        self.send_response(404); self.send_header('Content-Length', '0'); self.end_headers()

def fixed(code, post_only=False, hang=False, truncated=False):
    class H(http.server.BaseHTTPRequestHandler):
        def log_message(self, *a): pass
        def reply(self):
            if hang: time.sleep(30); return
            if truncated:
                b = b'--xyz\r\nContent-Type: application/dicom\r\n\r\nDICM-partial-data-without-end'
                self.send_response(200); self.send_header('Content-Type', 'multipart/related; type="application/dicom"; boundary=xyz'); self.end_headers(); self.wfile.write(b); return
            self.send_response(code); self.send_header('Content-Length', '0'); self.end_headers()
        def do_GET(self):
            if post_only:
                b = b'[]'; self.send_response(200); self.send_header('Content-Type', 'application/dicom+json'); self.send_header('Content-Length', '2'); self.end_headers(); self.wfile.write(b); return
            self.reply()
        def do_POST(self):
            n = int(self.headers.get('Content-Length', '0')); self.rfile.read(n); self.reply()
    return H

def serve(port, h):
    s = http.server.ThreadingHTTPServer(('127.0.0.1', port), h); threading.Thread(target=s.serve_forever, daemon=True).start()

serve(8711, Stow)
serve(8712, fixed(401)); serve(8713, fixed(403)); serve(8714, fixed(405, post_only=True)); serve(8715, fixed(0, hang=True))
serve(8716, fixed(406)); serve(8717, fixed(500)); serve(8718, fixed(200, truncated=True))
print('up', flush=True); threading.Event().wait()
