/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Safety and privacy notices, shared by the phone and computer apps. Each has a one-line version for the moment it
 * matters and a full page the user can open from that line, or any time from Settings › Privacy and safety.
 */
public final class Notices {
    public static final class Notice {
        public final String id, title, brief, full;
        Notice(String id, String title, String brief, String full) { this.id = id; this.title = title; this.brief = brief; this.full = full; }
    }

    public static final Notice MEDICAL = new Notice("medical", "Not a medical device",
            "For reference, teaching and patient use. Not for primary diagnosis.",
            "Insula is for reference, education, communication, and personal viewing of medical images: for example, reviewing images already reported "
                    + "elsewhere, teaching and case discussion, a patient viewing their own CD, or checking that a study transferred completely.\n\n"
                    + "Not intended for\n"
                    + "• Primary diagnosis, or any decision that relies only on images viewed in Insula\n"
                    + "• Mammography, or other reading that needs a calibrated display or regulatory clearance\n"
                    + "• Treatment planning, surgical navigation, or dose calculation\n"
                    + "• Emergency care as the only way of viewing images\n"
                    + "• Archiving: Insula is not a PACS or a system of record\n\n"
                    + "Regulatory status\nInsula is not registered, cleared, or certified as a medical device by any regulator, including CDSCO (India), "
                    + "the US FDA, or under the EU MDR.\n\n"
                    + "Limits to keep in mind\n"
                    + "• Ordinary screens aren't calibrated for diagnosis; brightness and room light change what you see.\n"
                    + "• Lossy JPEG and JPEG 2000 images are shown as stored; compression can hide or create detail.\n"
                    + "• Measurements use the file's pixel spacing. On radiographs this is often measured at the detector, so sizes are over-estimated.\n"
                    + "• MPR, MIP and 3D are interpolated; 3D tissue separation is rule-based and can mislabel structures.\n"
                    + "• Reference values shown with measurement shortcuts are for guidance only.\n\n"
                    + "The software comes with no warranty, as the GNU GPL v3 sets out.");

    public static final Notice ANONYMIZE = new Notice("anonymize", "Anonymized export",
            "Names, IDs, dates, UIDs and other identifiers are removed or replaced. Text burned into most images is not.",
            "How it works\nEach file is de-identified with the DICOM PS3.15 Basic Application Level Confidentiality Profile (Annex E). "
                    + "Every export gets its own new study, series, and image UIDs, so it can't be matched to the original study by UID, "
                    + "and the images still group and link correctly.\n\n"
                    + "What is removed\nPatient name and ID (replaced by ANONYMOUS and ANON, or ANONYMOUS^2 for a second patient), birth date, "
                    + "address and other patient details; accession number and study ID; institution, department, physician, and operator "
                    + "names; device serial numbers and station names; free-text comments; structured report content; overlays; and all private "
                    + "(vendor) tags except Insula's own 3D settings.\n\n"
                    + "What is changed\nAll dates are moved back by the same random number of days for the whole export, so the time between "
                    + "scans stays right. Times of day are kept.\n\n"
                    + "What is kept\nPatient sex, age, size, and weight; study, series, and protocol descriptions, unless they contain a name, "
                    + "ID, or date; and everything needed to show the images, such as pixel spacing and orientation.\n\n"
                    + "Text in the pixels\nOn uncompressed ultrasound images, Insula blacks out everything outside the scan area, where "
                    + "names and dates are usually drawn. Other text burned into the pixels, such as on scanned documents or screen captures, "
                    + "is not removed. Insula warns you when an image declares burned-in text, but not every device declares it. Always look "
                    + "through the images before sharing. For research datasets, check the result with your own de-identification review.");

    public static final Notice BURNED_IN = new Notice("burned", "Check before sharing",
            "Some images may have text burned into the pixels, which may show patient details.",
            "Some images declare Burned In Annotation (0028,0301) = YES, or are ultrasound, screen captures (including dose screens), documents, or photographs, "
                    + "which usually have text such as a name, ID, or date drawn into the picture itself. Before exporting, Insula offers to leave these out. "
                    + "Anonymization removes the identifying DICOM attributes and blacks out the area outside the scan on uncompressed ultrasound "
                    + "images, but it can't find text anywhere else in the pixels.\n\n"
                    + "Open the exported images and check them. If they show identifiers, don't share them, or crop or cover the text first.");

    public static final Notice IMAGES = new Notice("images", "Patient details in saved images",
            "Saved and copied images show the patient text on screen, unless you hide it.",
            "Images, PDFs, and copies you make include whatever is shown on the image, including the patient's name and ID in the corners.\n\n"
                    + "To leave them out\n• Turn on Teacher mode (More › Teacher mode), which hides patient details on screen and in exports, or\n"
                    + "• Turn on Settings › Privacy and safety › Hide patient details in exports.\n\n"
                    + "Text burned into the image pixels is never removed.");

    public static final Notice REPORT = new Notice("report", "Reports are public",
            "GitHub issues are public. Don't attach images that show patient details.",
            "Problems and suggestions go to the project's GitHub issues, which anyone can read.\n\n"
                    + "• Never attach real patient images, or screenshots that show names, IDs, or dates of birth.\n"
                    + "• Turn on Teacher mode, use the demo study, or crop screenshots first.\n"
                    + "• Your app and computer details are copied so you can paste them into the report. They contain no patient data.");

    public static final Notice HTTP = new Notice("http", "Unencrypted connection",
            "Plain http:// isn't encrypted. Use it only on a trusted local network.",
            "With http:// addresses, images, patient details, and passwords travel over the network unencrypted, so anyone on the same network "
                    + "could read them.\n\nUse https:// whenever the server supports it. Use http:// only on a trusted local network, for example an "
                    + "Orthanc server on your own computer.");

    public static final Notice STORAGE = new Notice("storage", "Where your studies are kept",
            "Studies stay on this device, in Insula's private folder. Nothing is sent to the developer.",
            "Insula has no accounts, ads, analytics, tracking, or crash reporting. It connects only to the PACS servers you add, links you "
                    + "enter, and GitHub when you check for updates.\n\n"
                    + "On a computer, studies, measurements, and settings are kept in your user account's application data folder. PACS passwords "
                    + "are encrypted there with a key only your account can read. People who can sign in to your account, and administrators, can "
                    + "read this folder, so use disk encryption (BitLocker, FileVault, or LUKS) and a screen lock. Uninstalling doesn't delete the "
                    + "folder: delete studies first, or remove the folder yourself.\n\n"
                    + "On a phone, studies are kept in app-private storage, which Android encrypts on modern devices and deletes when you uninstall.\n\n"
                    + "If you handle other people's medical images, you may have duties under data-protection law, such as India's DPDP Act 2023, "
                    + "the GDPR, or HIPAA.");

    public static final Notice VRT = new Notice("vrt", "3D is a beta feature",
            "3D views are for orientation and teaching. Measure and assess on the original slices.",
            "Automatic tissue separation is rule-based (thresholds and connectivity), not a validated segmentation. It separates tissue types, "
                    + "not organs, and can mislabel dense contrast in veins, streak artefacts, the scanner table, or unusual anatomy.\n\n"
                    + "Volumes are resampled to fit in memory, so fine detail is reduced. Use 3D for orientation, communication, and teaching; "
                    + "measure and assess on the source images.");

    public static final Notice[] ALL = {MEDICAL, STORAGE, IMAGES, ANONYMIZE, BURNED_IN, HTTP, REPORT, VRT};

    public static Notice get(String id) { for (Notice n : ALL) if (n.id.equals(id)) return n; return null; }

    private Notices() { }
}
