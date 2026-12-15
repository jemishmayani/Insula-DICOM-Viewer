# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""CT (64x64, 1 mm pixels, 30 slices 1 mm apart) and PET (32x32, 2 mm pixels, 15 slices 2 mm apart, offset by -1 mm)
of the same patient and frame of reference, with a hot sphere (radius 6 mm, 40000 Bq/ml) centred at x=20, y=-10,
z=15 mm on a 2000 Bq/ml background. PET weight 70 kg, 370 MBq, decay-corrected to ADMIN (no decay).
Usage: make_fusion.py <out dir>"""
import os, sys, warnings
warnings.filterwarnings("ignore")
import numpy as np
from pydicom.dataset import FileDataset, FileMetaDataset, Dataset
from pydicom.sequence import Sequence
from pydicom.uid import ExplicitVRLittleEndian, generate_uid
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
study, frame = generate_uid(), generate_uid()
C = np.array([20.0, -10.0, 15.0]); R = 6.0

def write(name, mod, series, num, k, origin, px, nx, pixels, extra=None):
    meta = FileMetaDataset()
    meta.MediaStorageSOPClassUID = "1.2.840.10008.5.1.4.1.1.128" if mod == "PT" else "1.2.840.10008.5.1.4.1.1.2"
    meta.MediaStorageSOPInstanceUID = generate_uid(); meta.TransferSyntaxUID = ExplicitVRLittleEndian
    ds = FileDataset(None, {}, file_meta=meta, preamble=b"\0" * 128)
    ds.SOPClassUID = meta.MediaStorageSOPClassUID; ds.SOPInstanceUID = meta.MediaStorageSOPInstanceUID
    ds.Modality = mod; ds.PatientName = "FUSION^TEST"; ds.PatientID = "FUS1"; ds.StudyDate = "20261201"; ds.SeriesDate = "20261201"; ds.SeriesTime = "110000"
    ds.StudyInstanceUID = study; ds.SeriesInstanceUID = series; ds.SeriesNumber = num; ds.SeriesDescription = name; ds.InstanceNumber = k + 1
    ds.FrameOfReferenceUID = frame
    ds.ImageOrientationPatient = [1, 0, 0, 0, 1, 0]; ds.ImagePositionPatient = [float(v) for v in origin]
    ds.PixelSpacing = [px, px]; ds.SliceThickness = px
    ds.Rows = ds.Columns = nx; ds.SamplesPerPixel = 1; ds.PhotometricInterpretation = "MONOCHROME2"
    ds.BitsAllocated = 16; ds.BitsStored = 16; ds.HighBit = 15; ds.PixelRepresentation = 0
    if extra: extra(ds)
    ds.PixelData = pixels.astype(np.uint16).tobytes()
    ds.save_as(os.path.join(out, "%s%03d.dcm" % (mod, k)), enforce_file_format=True)

ct = generate_uid()
for k in range(30):
    z = k * 1.0
    write("CT", "CT", ct, 1, k, [-32, -32, z], 1.0, 64, np.full((64, 64), 1040), lambda d: (setattr(d, "RescaleIntercept", -1024), setattr(d, "RescaleSlope", 1)))

def pet_extra(d):
    d.Units = "BQML"; d.DecayCorrection = "ADMIN"; d.PatientWeight = 70; d.RescaleSlope = 10; d.RescaleIntercept = 0
    rp = Dataset(); rp.RadionuclideTotalDose = 370e6; rp.RadionuclideHalfLife = 6586.2; rp.RadiopharmaceuticalStartTime = "100000"
    d.RadiopharmaceuticalInformationSequence = Sequence([rp])
pt = generate_uid()
for k in range(15):
    z = k * 2.0 - 1.0
    img = np.full((32, 32), 200)   # 2000 Bq/ml stored with slope 10
    for j in range(32):
        for i in range(32):
            x, y = -32 + i * 2.0, -32 + j * 2.0
            if (x - C[0]) ** 2 + (y - C[1]) ** 2 + (z - C[2]) ** 2 <= R * R: img[j, i] = 4000
    write("PET AC", "PT", pt, 2, k, [-32, -32, z], 2.0, 32, img, pet_extra)
print("ok")
