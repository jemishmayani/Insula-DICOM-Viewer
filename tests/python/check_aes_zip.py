# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Opens Insula's AES-256 ZIP with pyzipper (an independent WinZip AE-2 implementation that checks the HMAC)."""
import sys, os, pyzipper
d = sys.argv[1]; ok = True
with pyzipper.AESZipFile(os.path.join(d, "test.zip")) as z:
    z.setpassword(b"s3cret pw")
    names = [i.filename for i in z.infolist()]
    checks = [("3 entries", names == ["IMG00001.dcm", "IMG00002.dcm", "rand.bin"]),
              ("compressible entry decrypts and inflates exactly", z.read("IMG00001.dcm") == open(os.path.join(d, "big.bin"), "rb").read()),
              ("tiny entry", z.read("IMG00002.dcm") == b"hello"),
              ("random (stored) entry", z.read("rand.bin") == open(os.path.join(d, "rand.bin"), "rb").read())]
    z.setpassword(b"wrong password")
    try: z.read("IMG00002.dcm"); checks.append(("wrong password rejected", False))
    except Exception: checks.append(("wrong password rejected", True))
for name, good in checks:
    print(("   PASS " if good else "   FAIL ") + name); ok &= good
sys.exit(0 if ok else 1)
