#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes a synthetic X-ray angiography run (XA, multi-frame) for the DSA test.

The pixel values are X-ray intensities (Pixel Intensity Relationship LIN): I = 3000 * exp(-attenuation), where the
attenuation has smooth soft tissue, a sharp-edged bone band and, from frame 6, two contrast-filled vessels that add
exactly 0.15 at their centre lines. From frame 14 the patient has moved 2.5 pixels right and 1.5 pixels up. The file
names frames 1-3 as the mask (Mask Subtraction Sequence, AVG_SUB), asks for subtracted viewing, and records a
variable frame rate (Frame Time Vector: 66.7 ms for the first 10 frames, then 250 ms).

Usage: make_dsa_phantom.py <output.dcm>
"""
import sys
import numpy as np
import pydicom
from pydicom.dataset import Dataset, FileDataset, FileMetaDataset
from pydicom.sequence import Sequence
from pydicom.uid import ExplicitVRLittleEndian, generate_uid

W = H = 256
FRAMES = 24
CONTRAST_FROM = 6
MOVE_FROM, MOVE = 14, (2.5, -1.5)


def sig(v):
    return 1 / (1 + np.exp(-v))


def attenuation(f):
    y, x = np.mgrid[0:H, 0:W].astype(float)
    if f >= MOVE_FROM:      # anatomy moved right by MOVE[0], down by MOVE[1]
        x, y = x - MOVE[0], y - MOVE[1]
    a = 0.6 + 0.4 * np.sin(x / 9) * np.cos(y / 13)
    a += 0.8 * sig((x - 80) / 0.8) * sig((110 - x) / 0.8)              # bone band, sharp edges
    a += 0.5 * sig((60 - np.hypot(x - 180, y - 70)) / 0.8)             # a round bone
    if f >= CONTRAST_FROM:
        fill = min(1.0, (f - CONTRAST_FROM + 1) / 3)
        d1 = np.abs(y - (128 + 30 * np.sin(x / 40)))
        d2 = np.abs(x - (200 + 10 * np.cos(y / 30)))
        a += 0.15 * fill * (np.exp(-(d1 / 2.5) ** 2) + np.exp(-(d2 / 2.0) ** 2))
    return a


def main():
    out = sys.argv[1]
    frames = np.stack([np.round(3000 * np.exp(-attenuation(f))) for f in range(FRAMES)]).astype(np.uint16)

    meta = FileMetaDataset()
    meta.MediaStorageSOPClassUID = "1.2.840.10008.5.1.4.1.1.12.1"
    meta.MediaStorageSOPInstanceUID = generate_uid()
    meta.TransferSyntaxUID = ExplicitVRLittleEndian
    ds = FileDataset(out, {}, file_meta=meta, preamble=b"\0" * 128)
    ds.SOPClassUID = meta.MediaStorageSOPClassUID
    ds.SOPInstanceUID = meta.MediaStorageSOPInstanceUID
    ds.StudyInstanceUID = generate_uid()
    ds.SeriesInstanceUID = generate_uid()
    ds.PatientName = "PHANTOM^DSA"
    ds.PatientID = "DSA-1"
    ds.Modality = "XA"
    ds.StudyDescription = "DSA phantom"
    ds.SeriesDescription = "Synthetic run"
    ds.SeriesNumber = 1
    ds.InstanceNumber = 1
    ds.Rows, ds.Columns = H, W
    ds.NumberOfFrames = FRAMES
    ds.SamplesPerPixel = 1
    ds.PhotometricInterpretation = "MONOCHROME2"
    ds.BitsAllocated, ds.BitsStored, ds.HighBit, ds.PixelRepresentation = 16, 12, 11, 0
    ds.PixelIntensityRelationship = "LIN"
    ds.PixelIntensityRelationshipSign = 1
    ds.RecommendedViewingMode = "SUB"
    ds.FrameIncrementPointer = 0x00181065
    ds.FrameTimeVector = [0] + [66.7] * 9 + [250] * (FRAMES - 10)
    m = Dataset()
    m.MaskOperation = "AVG_SUB"
    m.MaskFrameNumbers = [1, 2, 3]
    m.ApplicableFrameRange = [1, FRAMES]
    ds.MaskSubtractionSequence = Sequence([m])
    ds.PixelData = frames.tobytes()
    ds.save_as(out, enforce_file_format=True)


if __name__ == "__main__":
    main()
