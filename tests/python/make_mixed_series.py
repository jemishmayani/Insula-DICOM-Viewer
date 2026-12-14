# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes mixed series for GroupingTest: a CT series with a 3-plane localizer and 20 axial slices, an MR dual-echo
series (echo 1 and 2 interleaved at 12 positions), a DWI series (b=0 and b=1000 at 10 positions), an MR spine
series with three disc stacks angled 0, 12 and -15 degrees, a dynamic series (8 positions x 5 time points, which
must stay together), and a plain series. Usage: make_mixed_series.py <out dir>"""
import os, sys, math, warnings
warnings.filterwarnings("ignore")
import numpy as np, pydicom
from pydicom.dataset import FileDataset, FileMetaDataset
from pydicom.uid import ExplicitVRLittleEndian, generate_uid

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
study = generate_uid(); n = [0]

def img(series, num, desc, mod, orient, pos, rows=32, cols=32, itype="ORIGINAL\\PRIMARY\\AXIAL", echo=None, b=None, inst=1, acq=None, value=None):
    meta = FileMetaDataset(); meta.MediaStorageSOPClassUID = "1.2.840.10008.5.1.4.1.1.4" if mod == "MR" else "1.2.840.10008.5.1.4.1.1.2"
    meta.MediaStorageSOPInstanceUID = generate_uid(); meta.TransferSyntaxUID = ExplicitVRLittleEndian
    ds = FileDataset(None, {}, file_meta=meta, preamble=b"\0" * 128)
    ds.SOPClassUID = meta.MediaStorageSOPClassUID; ds.SOPInstanceUID = meta.MediaStorageSOPInstanceUID
    ds.Modality = mod; ds.PatientName = "TEST^MIXED"; ds.PatientID = "MIX1"; ds.StudyDate = "20261215"
    ds.StudyInstanceUID = study; ds.SeriesInstanceUID = series; ds.SeriesNumber = num; ds.SeriesDescription = desc
    ds.InstanceNumber = inst; ds.ImageType = itype.split("\\")
    ds.ImageOrientationPatient = [float(x) for x in orient]; ds.ImagePositionPatient = [float(x) for x in pos]
    ds.PixelSpacing = [1.0, 1.0]; ds.SliceThickness = 3.0
    ds.Rows, ds.Columns = rows, cols; ds.SamplesPerPixel = 1; ds.PhotometricInterpretation = "MONOCHROME2"
    ds.BitsAllocated = 16; ds.BitsStored = 12; ds.HighBit = 11; ds.PixelRepresentation = 0
    if echo is not None: ds.EchoNumbers = echo
    if b is not None: ds.add_new(0x00189087, "FD", float(b))
    if acq is not None: ds.AcquisitionTime = acq
    px = np.random.default_rng(n[0]).integers(0, 1000, rows * cols).astype(np.uint16)
    if value is not None: px[:] = value
    ds.PixelData = px.tobytes()
    n[0] += 1
    ds.save_as(os.path.join(out, "%04d.dcm" % n[0]), enforce_file_format=True)

AX, COR, SAG = [1, 0, 0, 0, 1, 0], [1, 0, 0, 0, 0, -1], [0, 1, 0, 0, 0, -1]
s = generate_uid()   # 1. CT: 3-plane localizer + 20 axial
for k, o in enumerate([AX, COR, SAG]): img(s, 1, "Head", "CT", o, [0, 0, 0], 64, 64, "ORIGINAL\\PRIMARY\\LOCALIZER", inst=k + 1)
for z in range(20): img(s, 1, "Head", "CT", AX, [0, 0, z * 3], inst=10 + z)
s = generate_uid()   # 2. MR dual echo
for z in range(12):
    for e in (1, 2): img(s, 2, "PD/T2", "MR", AX, [0, 0, z * 4], echo=e, inst=z * 2 + e)
s = generate_uid()   # 3. DWI
for z in range(10):
    for b in (0, 1000): img(s, 3, "DWI", "MR", AX, [0, 0, z * 5], b=b, inst=z * 2 + (b > 0) + 1)
s = generate_uid()   # 4. spine: three angled disc stacks of 5 slices
for d, ang in enumerate((0, 12, -15)):
    a = math.radians(ang); o = [1, 0, 0, 0, math.cos(a), -math.sin(a)]
    for k in range(5): img(s, 4, "T2 axial discs", "MR", o, [0, 0, d * 40 + k * 3], inst=d * 5 + k + 1)
s = generate_uid()   # 5. dynamic: same positions over time, no echo/b differences
for t in range(5):
    for z in range(8): img(s, 5, "Perfusion", "MR", AX, [0, 0, z * 5], inst=t * 8 + z + 1)
s = generate_uid()   # 6. plain axial
for z in range(15): img(s, 6, "Plain", "CT", AX, [0, 0, z * 2], inst=z + 1)
s = generate_uid()   # 7. perfusion with acquisition times: 3 positions x 6 time points 4 s apart; value = 100 + 50 * t
for t in range(6):
    for z in range(3): img(s, 7, "Perfusion timed", "CT", AX, [0, 0, z * 10], inst=t * 3 + z + 1, acq="1000%02d" % (t * 4), value=100 + 50 * t + z)
print(n[0], "files")
