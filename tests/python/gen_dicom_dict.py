# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Usage: python3 tests/python/gen_dicom_dict.py core/src/com/insula/dicomviewer/DicomDict.java
# Writes DicomDict.java: every public tag of DICOM PS3.6 with its VR and name, from pydicom's copy of the standard.
import sys, pydicom
from pydicom._dicom_dict import DicomDictionary
out = sys.argv[1]
ent = []
for tag, (vr, vm, name, retired, kw) in sorted(DicomDictionary.items()):
    if tag > 0xFFFFFFFF: continue
    v = vr.split(" or ")[0].strip()
    if v in ("OB", "OW") and " or " in vr: v = "OW" if "OW" in vr else v
    if len(v) != 2: continue
    nm = name.replace(";", ",").replace("\\", "/").replace('"', "'")
    ent.append("%08X%s%s" % (tag, v, nm))
chunks, cur, size = [], [], 0
for e in ent:
    if size + len(e.encode()) + 1 > 30000: chunks.append(cur); cur, size = [], 0
    cur.append(e); size += len(e.encode()) + 1
chunks.append(cur)
with open(out, "w", encoding="utf-8") as f:
    f.write('''// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.util.HashMap;

/**
 * Every public attribute of DICOM PS3.6 (Data Dictionary) with its value representation and name, generated from
 * pydicom %s's copy of the standard by tests/python/gen_dicom_dict.py. Implicit VR files carry no VRs, so without the
 * full table a date, a name or a sequence outside a short list was read as unknown bytes: anonymization copied it
 * unchanged and features such as ultrasound calibration, echo numbers and b-values went missing.
 */
final class DicomDict {
    private DicomDict() { }
    static final HashMap<Integer, String[]> M = new HashMap<>(%d);
''' % (pydicom.__version__, len(ent) * 2))
    for i, c in enumerate(chunks):
        f.write('    private static final String D%d = "%s";\n' % (i, ";".join(c).replace('"', '\\"')))
    f.write('    static {\n        for (String d : new String[]{%s}) {\n' % ", ".join("D%d" % i for i in range(len(chunks))))
    f.write('''            for (String l : d.split(";")) {
                if (l.length() < 11) continue;
                M.put((int) Long.parseLong(l.substring(0, 8), 16), new String[]{l.substring(8, 10), l.substring(10)});
            }
        }
    }
}
''')
print(len(ent), "tags,", len(chunks), "chunks")
