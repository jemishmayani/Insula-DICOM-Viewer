/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import javax.swing.SwingUtilities;

/** The computer's DICOM receiver (Settings › PACS › Receive images): starts with Insula when on, imports what arrives. */
final class DeskScp {
    private DeskScp() { }

    static volatile int received;
    static volatile long lastRefresh;
    static javax.swing.Timer timer;

    static KV p() { return DeskActions.prefs(); }

    /** Starts or stops the receiver to match the settings. Returns an error message, or null. */
    static String apply() {
        DimseLink.Receiver.stop();
        if (!p().getBoolean("scp_on", false)) return null;
        String ae = p().getString("scp_ae", "INSULA");
        int port = p().getInt("scp_port", 11112);
        try {
            DimseLink.Receiver.start(ae, port, p().getString("scp_allow", ""), new Dimse.ScpListener() {
                public void received(java.io.File f, String callingAe) {
                    received++;
                    // Refresh the library once things go quiet (and at most every few seconds while images stream in).
                    SwingUtilities.invokeLater(() -> {
                        if (timer == null) { timer = new javax.swing.Timer(1500, e -> { if (DeskLibrary.instance != null) DeskLibrary.instance.refresh(); }); timer.setRepeats(false); }
                        timer.restart();
                        long now = System.currentTimeMillis();
                        if (now - lastRefresh > 5000) { lastRefresh = now; if (DeskLibrary.instance != null) DeskLibrary.instance.refresh(); }
                    });
                }
                public void error(String msg) { }
            });
            return null;
        } catch (Exception e) {
            p().edit().putBoolean("scp_on", false).apply();
            return e.getMessage();
        }
    }

    static String status() {
        Dimse.Scp s = DimseLink.Receiver.running();
        if (s == null) return "Not receiving.";
        String host = "this computer";
        try { host = java.net.InetAddress.getLocalHost().getHostAddress(); } catch (Exception ignored) { }
        return "Receiving as " + p().getString("scp_ae", "INSULA") + " at " + host + " port " + p().getInt("scp_port", 11112) + (received > 0 ? " · " + received + " images so far" : "") + ".";
    }
}
