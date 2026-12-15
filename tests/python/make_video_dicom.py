# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Encodes a 24-frame 96x64 test video with ffmpeg (H.264 and MPEG-2) and wraps each in DICOM video files
(transfer syntaxes 1.2.840.10008.1.2.4.102 and .100). Frame k has a white square at x = 4k. Usage: make_video_dicom.py <out dir>"""
import os, sys, subprocess, warnings
warnings.filterwarnings("ignore")
import numpy as np
from pydicom.dataset import FileDataset, FileMetaDataset
from pydicom.encaps import encapsulate
from pydicom.uid import generate_uid, UID
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
W, H, N = 96, 64, 24
raw = bytearray()
for k in range(N):
    f = np.full((H, W, 3), 40, np.uint8); f[20:44, 4 * k:4 * k + 16] = 255; raw += f.tobytes()
encoders = subprocess.run(["ffmpeg", "-hide_banner", "-encoders"], capture_output=True, text=True).stdout
todo = [("libx264", "h264", "1.2.840.10008.1.2.4.102"), ("mpeg2video", "mpeg2video", "1.2.840.10008.1.2.4.100")]
if "libx265" in encoders: todo.append(("libx265", "hevc", "1.2.840.10008.1.2.4.107"))
for codec, fmt, ts in todo:
    args = ["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "%dx%d" % (W, H), "-r", "25", "-i", "pipe:0"]
    if codec == "libx264": args += ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-profile:v", "high", "-crf", "12"]
    elif codec == "libx265": args += ["-c:v", "libx265", "-pix_fmt", "yuv420p", "-x265-params", "log-level=error:crf=12"]
    else: args += ["-c:v", "mpeg2video", "-pix_fmt", "yuv420p", "-q:v", "2"]
    args += ["-f", fmt, "pipe:1"]
    stream = subprocess.run(args, input=bytes(raw), capture_output=True, check=True).stdout
    meta = FileMetaDataset(); meta.MediaStorageSOPClassUID = "1.2.840.10008.5.1.4.1.1.77.1.4.1"  # Video Photographic
    meta.MediaStorageSOPInstanceUID = generate_uid(); meta.TransferSyntaxUID = UID(ts)
    ds = FileDataset(None, {}, file_meta=meta, preamble=b"\0" * 128)
    ds.SOPClassUID = meta.MediaStorageSOPClassUID; ds.SOPInstanceUID = meta.MediaStorageSOPInstanceUID
    ds.Modality = "XC"; ds.PatientName = "VIDEO^TEST"; ds.PatientID = "VID1"; ds.StudyInstanceUID = generate_uid(); ds.SeriesInstanceUID = generate_uid()
    ds.Rows, ds.Columns = H, W; ds.SamplesPerPixel = 3; ds.PhotometricInterpretation = "YBR_PARTIAL_420"; ds.PlanarConfiguration = 0
    ds.BitsAllocated = 8; ds.BitsStored = 8; ds.HighBit = 7; ds.PixelRepresentation = 0; ds.NumberOfFrames = N
    ds.FrameTime = 40.0; ds.CineRate = 25
    ds.PixelData = encapsulate([stream[i:i + 4000] for i in range(0, len(stream), 4000)], has_bot=False) if False else encapsulate([stream])
    ds["PixelData"].is_undefined_length = True; ds["PixelData"].VR = "OB"
    ds.save_as(os.path.join(out, fmt + ".dcm"), enforce_file_format=True)
print("ok")
