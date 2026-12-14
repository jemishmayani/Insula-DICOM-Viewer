/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/** A measurement or annotation on one image, in image pixel coordinates, and the tool numbers that create them. */
public final class Ann {
    public static final int T_WL = 0, T_PAN = 1, T_SCROLL = 2, T_ZOOM = 3, T_LENGTH = 4, T_ANGLE = 5, T_COBB = 6,
            T_ELLIPSE = 7, T_RECT = 8, T_PROBE = 9, T_ARROW = 10, T_CROSS = 11, T_ERASE = 12, T_ORBIT = 13, T_CURVE = 14, T_SELECT = 15,
            T_PTLINE = 16, T_ABC = 17,
            // 1.12: circle ROI (centre, edge point), freehand ROI and open path (any number of points), ratio of two
            // lengths (8 values, as Cobb), text label (one point), and two pointer modes that make no annotation.
            T_CIRCLE = 18, T_FREEHAND = 19, T_PATH = 20, T_RATIO = 21, T_TEXT = 22, T_TRI = 23, T_MAGNIFY = 24;

    /** Annotation types that measure (shown with Measurements) rather than label (shown with Annotations). */
    public static boolean isLabel(int t) { return t == T_ARROW || t == T_TEXT; }

    public final int type;
    public final float[] p;
    public String text = "";
    public boolean done;

    public Ann(int t, float[] p) { type = t; this.p = p; }
    public Ann copy() { Ann a = new Ann(type, p.clone()); a.text = text; a.done = done; return a; }
}
