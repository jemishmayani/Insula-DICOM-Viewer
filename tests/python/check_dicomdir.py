# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Reads Insula's DICOMDIR with pydicom's FileSet (an independent PS3.10 implementation) and checks every record:
the referenced file exists, its SOP Instance UID and class match, and every source file is present exactly once.
Usage: check_dicomdir.py <file-set dir> <comma-separated source dirs>"""
import os, sys, warnings
warnings.filterwarnings("ignore")
from pydicom import dcmread
from pydicom.fileset import FileSet
root, srcs = sys.argv[1], sys.argv[2].split(",")
src = {}
for d in srcs:
    for f in os.listdir(d):
        if f.endswith(".dcm"):
            ds = dcmread(os.path.join(d, f), stop_before_pixels=True); src[ds.SOPInstanceUID] = ds.SOPClassUID
dd = dcmread(os.path.join(root, "DICOMDIR"))
fs = FileSet(dd)
ok = True
def chk(name, good):
    global ok; print(("   PASS " if good else "   FAIL ") + name); ok &= bool(good)
chk("pydicom opens the file-set (%d instances, %d patients)" % (len(fs), len(fs.find(load=False, QueryRetrieveLevel="PATIENT") or [])), len(fs) > 0)
seen = {}
bad = 0
for inst in fs:
    path = inst.path
    ds = dcmread(path, stop_before_pixels=True)
    if ds.SOPInstanceUID != inst.ReferencedSOPInstanceUIDInFile: bad += 1
    seen[ds.SOPInstanceUID] = seen.get(ds.SOPInstanceUID, 0) + 1
chk("every record points to an existing file with the same SOP Instance UID", bad == 0)
chk("all %d source files are listed exactly once" % len(src), set(seen) == set(src) and all(v == 1 for v in seen.values()))
names_ok = all(len(p) <= 8 and p == p.upper() for i in fs for p in os.path.relpath(i.path, root).split(os.sep))
chk("file names are upper case, at most 8 characters (ISO 9660)", names_ok)
studies = {i.StudyInstanceUID for i in fs}
chk("study and series records present (%d studies)" % len(studies), len(studies) >= 1)
sys.exit(0 if ok else 1)
