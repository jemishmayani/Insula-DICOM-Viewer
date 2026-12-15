# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""A small PACS for DimseTest, built on pynetdicom: C-ECHO, Study Root C-FIND / C-MOVE / C-GET, and C-STORE into a
folder. Usage: mock_dimse.py <port> <ae title> <folder of DICOM files> <store folder> <move dest port>"""
import os, sys, logging
from pydicom import dcmread
from pydicom.dataset import Dataset
from pynetdicom import AE, evt, AllStoragePresentationContexts, StoragePresentationContexts
from pynetdicom.sop_class import (Verification, StudyRootQueryRetrieveInformationModelFind,
                                  StudyRootQueryRetrieveInformationModelMove, StudyRootQueryRetrieveInformationModelGet)
logging.getLogger("pynetdicom").setLevel(logging.ERROR if not os.environ.get("DEBUG") else logging.DEBUG); logging.basicConfig()
port, title, src, store, dest_port = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
os.makedirs(store, exist_ok=True)
files = [dcmread(os.path.join(src, f)) for f in sorted(os.listdir(src)) if f.endswith(".dcm")]

def studies():
    out = {}
    for ds in files: out.setdefault(ds.StudyInstanceUID, []).append(ds)
    return out

def on_find(event):
    q = event.identifier
    for uid, dss in studies().items():
        d0 = dss[0]
        if getattr(q, "PatientID", "") and q.PatientID != d0.PatientID: continue
        if getattr(q, "StudyInstanceUID", "") and q.StudyInstanceUID != uid: continue
        r = Dataset()
        r.QueryRetrieveLevel = "STUDY"; r.StudyInstanceUID = uid; r.PatientID = d0.PatientID; r.PatientName = d0.PatientName
        r.StudyDate = d0.get("StudyDate", ""); r.ModalitiesInStudy = sorted({d.Modality for d in dss})
        r.NumberOfStudyRelatedInstances = len(dss); r.StudyDescription = "Test study"; r.AccessionNumber = "ACC1"
        yield 0xFF00, r

def matching(identifier):
    return [d for d in files if d.StudyInstanceUID == identifier.StudyInstanceUID]

def on_move(event):
    if event.move_destination.strip() != b"INSULA" and event.move_destination.strip() != "INSULA":
        yield (None, None); return
    yield ("127.0.0.1", dest_port)
    m = matching(event.identifier)
    yield len(m)
    for d in m: yield 0xFF00, d

def on_get(event):
    m = matching(event.identifier)
    yield len(m)
    for d in m: yield 0xFF00, d

def on_store(event):
    ds = event.dataset; ds.file_meta = event.file_meta
    ds.save_as(os.path.join(store, ds.SOPInstanceUID + ".dcm"), enforce_file_format=True)
    return 0x0000

ae = AE(ae_title=title)
ae.add_supported_context(Verification)
ae.add_supported_context(StudyRootQueryRetrieveInformationModelFind)
ae.add_supported_context(StudyRootQueryRetrieveInformationModelMove)
ae.add_supported_context(StudyRootQueryRetrieveInformationModelGet)
for cx in StoragePresentationContexts: ae.add_supported_context(cx.abstract_syntax, scu_role=True, scp_role=True)
for cx in StoragePresentationContexts[:80]: ae.add_requested_context(cx.abstract_syntax)
ae.require_called_aet = True
print("ready", flush=True)
ae.start_server(("127.0.0.1", port), block=True, evt_handlers=[(evt.EVT_C_FIND, on_find), (evt.EVT_C_MOVE, on_move), (evt.EVT_C_GET, on_get), (evt.EVT_C_STORE, on_store)])
