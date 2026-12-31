/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/** Opens a download link, following the redirects that file-sharing sites and "http" links answer with. */
final class Links {
    private Links() { }

    /**
     * The connection to read from. Java follows redirects only within http or within https, so a link that starts with
     * http and moves to https used to end on the redirect page ("the link didn't contain DICOM files"). Moving from
     * https back to http is refused: the file would travel unprotected although the link promised otherwise.
     */
    static HttpURLConnection open(String url) throws IOException {
        URL u = new URL(url);
        for (int hop = 0; hop < 10; hop++) {
            String p = u.getProtocol();
            if (!p.equals("http") && !p.equals("https")) throw new IOException("The link leads to something that isn't a web address.");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(120000);
            c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            if (code >= 400) { c.disconnect(); throw new IOException("The server answered HTTP " + code + "."); }
            String to = c.getHeaderField("Location");
            if (code < 300 || code == 304 || to == null) return c;
            c.disconnect();
            URL next = new URL(u, to);
            if (p.equals("https") && next.getProtocol().equals("http")) throw new IOException("The link moves from a secure address to one that isn't, so it wasn't followed.");
            u = next;
        }
        throw new IOException("The link keeps redirecting and never reaches a file.");
    }
}
