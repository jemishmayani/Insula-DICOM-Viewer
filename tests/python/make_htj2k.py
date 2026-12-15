# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Wraps the HTJ2K test codestreams in tests/data/htj2k as DICOM files and prints their paths.

The codestreams were made with OpenJPH (github.com/aous72/OpenJPH) from a CT slice of the Panoramix test
series: signed 16-bit lossless, odd size with 32x32 code-blocks and LRCP precincts, 64x64 tiles with tile-parts
(RPCL, TS .202), lossy 9/7, and 8-bit RGB with the reversible colour transform. pydicom's reference decoder
(OpenJPEG through pylibjpeg) checks Insula's pixels in compare_pixels.py.
"""
import os
import sys
import warnings

import numpy as np
from pydicom.dataset import Dataset, FileMetaDataset
from pydicom.encaps import encapsulate
from pydicom.uid import generate_uid

warnings.filterwarnings("ignore")
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
src = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", "htj2k")
CASES = [  # file, transfer syntax, rows, cols, samples, signed
    ("ct_lossless.j2c", "1.2.840.10008.1.2.4.201", 120, 160, 1, 1),
    ("ct_odd_blocks32.j2c", "1.2.840.10008.1.2.4.201", 75, 97, 1, 1),
    ("ct_tiles_rpcl.j2c", "1.2.840.10008.1.2.4.202", 120, 160, 1, 1),
    ("ct_lossy.j2c", "1.2.840.10008.1.2.4.203", 120, 160, 1, 1),
    ("rgb_lossless.j2c", "1.2.840.10008.1.2.4.201", 64, 96, 3, 0),
]
for name, ts, rows, cols, spp, signed in CASES:
    cs = open(os.path.join(src, name), "rb").read()
    meta = FileMetaDataset()
    meta.MediaStorageSOPClassUID = "1.2.840.10008.5.1.4.1.1.2" if spp == 1 else "1.2.840.10008.5.1.4.1.1.7"
    meta.MediaStorageSOPInstanceUID = generate_uid()
    meta.TransferSyntaxUID = ts
    ds = Dataset()
    ds.file_meta = meta
    ds.SOPClassUID, ds.SOPInstanceUID = meta.MediaStorageSOPClassUID, meta.MediaStorageSOPInstanceUID
    ds.PatientName, ds.PatientID, ds.Modality = "HTJ2K^Test", "HTJ2K", "CT" if spp == 1 else "OT"
    ds.StudyInstanceUID, ds.SeriesInstanceUID = generate_uid(), generate_uid()
    ds.Rows, ds.Columns, ds.SamplesPerPixel = rows, cols, spp
    ds.PhotometricInterpretation = "MONOCHROME2" if spp == 1 else "RGB"
    if spp == 3:
        ds.PlanarConfiguration = 0
    ds.BitsAllocated = 16 if spp == 1 else 8
    ds.BitsStored = 16 if spp == 1 else 8
    ds.HighBit = ds.BitsStored - 1
    ds.PixelRepresentation = signed
    if spp == 1:
        ds.RescaleIntercept, ds.RescaleSlope = 0, 1
        ds.WindowCenter, ds.WindowWidth = 40, 400
    ds.PixelData = encapsulate([cs])
    ds["PixelData"].VR = "OB"
    p = os.path.join(out, "HTJ2K_" + name.replace(".j2c", ".dcm"))
    ds.save_as(p, enforce_file_format=True)
    print(p)
