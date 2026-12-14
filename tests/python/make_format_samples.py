# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes small test objects for FormatsTest: ultrasound with region calibration, an encapsulated PDF, a dose-report
SR, a truncated file, and the overlay reference from pydicom. Usage: make_format_samples.py <out dir>"""
import os, sys, json, warnings
warnings.filterwarnings("ignore")
import numpy as np, pydicom
from pydicom.dataset import Dataset, FileDataset, FileMetaDataset
from pydicom.sequence import Sequence
from pydicom.uid import ExplicitVRLittleEndian, generate_uid
from pydicom.data import get_testdata_file

out = sys.argv[1]; os.makedirs(out, exist_ok=True)

def base(sop_class, modality):
    meta = FileMetaDataset(); meta.MediaStorageSOPClassUID = sop_class; meta.MediaStorageSOPInstanceUID = generate_uid()
    meta.TransferSyntaxUID = ExplicitVRLittleEndian
    ds = FileDataset(None, {}, file_meta=meta, preamble=b"\0" * 128)
    ds.SOPClassUID = sop_class; ds.SOPInstanceUID = meta.MediaStorageSOPInstanceUID
    ds.Modality = modality; ds.PatientName = "TEST^FORMATS"; ds.PatientID = "F1"
    ds.StudyInstanceUID = generate_uid(); ds.SeriesInstanceUID = generate_uid(); ds.StudyDate = "20261201"
    return ds

# 1. ultrasound, no Pixel Spacing, two regions: a small Doppler strip (s, cm/s) and the 2D tissue image at 0.02 cm/pixel
us = base("1.2.840.10008.5.1.4.1.1.6.1", "US")
us.Rows, us.Columns = 120, 160; us.SamplesPerPixel = 1; us.PhotometricInterpretation = "MONOCHROME2"
us.BitsAllocated = us.BitsStored = 8; us.HighBit = 7; us.PixelRepresentation = 0
us.PixelData = (np.arange(120 * 160) % 256).astype(np.uint8).tobytes()
r1 = Dataset(); r1.RegionSpatialFormat = 1; r1.RegionDataType = 1; r1.RegionFlags = 0
r1.RegionLocationMinX0, r1.RegionLocationMinY0, r1.RegionLocationMaxX1, r1.RegionLocationMaxY1 = 10, 10, 150, 90
r1.PhysicalUnitsXDirection = 3; r1.PhysicalUnitsYDirection = 3; r1.PhysicalDeltaX = 0.02; r1.PhysicalDeltaY = 0.025
r2 = Dataset(); r2.RegionSpatialFormat = 3; r2.RegionDataType = 3; r2.RegionFlags = 0
r2.RegionLocationMinX0, r2.RegionLocationMinY0, r2.RegionLocationMaxX1, r2.RegionLocationMaxY1 = 0, 95, 159, 119
r2.PhysicalUnitsXDirection = 4; r2.PhysicalUnitsYDirection = 7; r2.PhysicalDeltaX = 0.01; r2.PhysicalDeltaY = 2.0
us.SequenceOfUltrasoundRegions = Sequence([r2, r1])
us.save_as(os.path.join(out, "us_regions.dcm"), enforce_file_format=True)

# 2. encapsulated PDF
pdf = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n"
doc = base("1.2.840.10008.5.1.4.1.1.104.1", "DOC")
doc.DocumentTitle = "Discharge summary"; doc.MIMETypeOfEncapsulatedDocument = "application/pdf"
doc.EncapsulatedDocument = pdf + (b"\0" if len(pdf) % 2 else b"")
doc.save_as(os.path.join(out, "report.pdf.dcm"), enforce_file_format=True)

# 3. a CT dose report (tiny X-ray Radiation Dose SR)
def code(v, s, m): c = Dataset(); c.CodeValue = v; c.CodingSchemeDesignator = s; c.CodeMeaning = m; return c
sr = base("1.2.840.10008.5.1.4.1.1.88.67", "SR")
sr.ValueType = "CONTAINER"; sr.ConceptNameCodeSequence = [code("113701", "DCM", "X-Ray Radiation Dose Report")]
sr.CompletionFlag = "COMPLETE"; sr.VerificationFlag = "UNVERIFIED"; sr.ContinuityOfContent = "SEPARATE"
acc = Dataset(); acc.RelationshipType = "CONTAINS"; acc.ValueType = "CONTAINER"; acc.ContinuityOfContent = "SEPARATE"
acc.ConceptNameCodeSequence = [code("113811", "DCM", "CT Accumulated Dose Data")]
num = Dataset(); num.RelationshipType = "CONTAINS"; num.ValueType = "NUM"
num.ConceptNameCodeSequence = [code("113813", "DCM", "CT Dose Length Product Total")]
mv = Dataset(); mv.NumericValue = "512.3"; mv.MeasurementUnitsCodeSequence = [code("mGy.cm", "UCUM", "mGy.cm")]
num.MeasuredValueSequence = [mv]
acc.ContentSequence = [num]
txt = Dataset(); txt.RelationshipType = "CONTAINS"; txt.ValueType = "TEXT"; txt.ConceptNameCodeSequence = [code("121106", "DCM", "Comment")]
txt.TextValue = "Head CT without contrast"
sr.ContentSequence = [acc, txt]
sr.save_as(os.path.join(out, "dose.sr.dcm"), enforce_file_format=True)

# 4. overlay reference from pydicom
ov = get_testdata_file("examples_overlay.dcm")
d = pydicom.dcmread(ov); a = d.overlay_array(0x6000)
json.dump({"file": ov, "count": int(a.sum()), "first": [int(x) for x in np.argwhere(a)[0]]}, open(os.path.join(out, "overlay.json"), "w"))
# 5. PET for SUV: 70 kg, 370 MBq F-18 (half-life 6586.2 s) at 10:00:00, series at 11:00:00, decay-corrected to START,
#    a 16x16 image of 5000 Bq/ml stored as 500 with slope 10, and one hot pixel of 80000 Bq/ml.
pt = base("1.2.840.10008.5.1.4.1.1.128", "PT")
pt.Rows = pt.Columns = 16; pt.SamplesPerPixel = 1; pt.PhotometricInterpretation = "MONOCHROME2"
pt.BitsAllocated = pt.BitsStored = 16; pt.HighBit = 15; pt.PixelRepresentation = 0
px = np.full((16, 16), 500, np.uint16); px[8, 8] = 8000
pt.PixelData = px.tobytes(); pt.RescaleSlope = 10; pt.RescaleIntercept = 0
pt.Units = "BQML"; pt.DecayCorrection = "START"; pt.PatientWeight = 70
pt.SeriesDate = "20261201"; pt.SeriesTime = "110000"; pt.PixelSpacing = [4, 4]
rp = Dataset(); rp.RadiopharmaceuticalStartDateTime = "20261201100000"; rp.RadiopharmaceuticalStartTime = "100000"
rp.RadionuclideTotalDose = 370e6; rp.RadionuclideHalfLife = 6586.2
pt.RadiopharmaceuticalInformationSequence = Sequence([rp])
pt.save_as(os.path.join(out, "pet.dcm"), enforce_file_format=True)
print("ok")
