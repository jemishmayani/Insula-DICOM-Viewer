// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * Mouse pointers for the viewer tools: a plain arrow with a small badge showing the tool (window level, zoom,
 * rotate), an open hand for pan, a thin crosshair with a gap for measuring. No resize arrows, which suggest resizing.
 */
final class DeskCursors {
    private DeskCursors() { }

    static final Map<String, Cursor> CACHE = new HashMap<>();

    static Cursor arrow() { return Cursor.getDefaultCursor(); }

    /** The system arrow plus a badge icon at the lower right. */
    static Cursor badge(String icon) {
        return CACHE.computeIfAbsent("b:" + icon, k -> make((g, s) -> {
            drawArrow(g, s);
            int b = (int) (s * 0.5), x = s - b - 1, y = s - b - 1;
            g.setColor(new Color(0, 0, 0, 200));
            g.fillRoundRect(x - 1, y - 1, b + 2, b + 2, 6, 6);
            BufferedImage ic = new BufferedImage(b, b, BufferedImage.TYPE_INT_ARGB);
            Graphics2D gi = ic.createGraphics();
            new DeskIcons(icon, b - 2, Color.WHITE).paintIcon(null, gi, 1, 1);
            gi.dispose();
            g.drawImage(ic, x, y, null);
        }, 1, 1, "insula-" + icon));
    }

    /** An open hand, centred. */
    static Cursor hand() {
        return CACHE.computeIfAbsent("hand", k -> make((g, s) -> outlinedIcon(g, "hand", s), -1, -1, "insula-hand"));
    }

    /** A thin crosshair with an open centre, so the point being marked stays visible. */
    static Cursor cross() {
        return CACHE.computeIfAbsent("cross", k -> make((g, s) -> {
            int c = s / 2, gap = Math.max(3, s / 10), len = s / 2 - 2;
            for (int pass = 0; pass < 2; pass++) {
                g.setColor(pass == 0 ? new Color(0, 0, 0, 210) : Color.WHITE);
                g.setStroke(new BasicStroke(pass == 0 ? 3f : 1.2f));
                g.drawLine(c - len, c, c - gap, c); g.drawLine(c + gap, c, c + len, c);
                g.drawLine(c, c - len, c, c - gap); g.drawLine(c, c + gap, c, c + len);
            }
        }, -1, -1, "insula-cross"));
    }

    interface Painter { void paint(Graphics2D g, int size); }

    /** hx, hy: hot spot; -1 for the centre. */
    static Cursor make(Painter p, int hx, int hy, String name) {
        Toolkit tk = Toolkit.getDefaultToolkit();
        Dimension d = tk.getBestCursorSize(32, 32);
        int s = d.width <= 0 ? 32 : d.width;
        if (s == 0) return Cursor.getDefaultCursor();
        BufferedImage im = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        p.paint(g, s);
        g.dispose();
        try { return tk.createCustomCursor(im, new Point(hx < 0 ? s / 2 : hx, hy < 0 ? s / 2 : hy), name); }
        catch (Exception e) { return Cursor.getDefaultCursor(); }
    }

    static void drawArrow(Graphics2D g, int s) {
        double k = s / 32.0;
        Path2D a = new Path2D.Double();
        double[][] pts = {{1, 1}, {1, 19}, {5.5, 15}, {8.5, 22}, {11.5, 20.8}, {8.6, 14}, {14.5, 14}};
        a.moveTo(pts[0][0] * k, pts[0][1] * k);
        for (int i = 1; i < pts.length; i++) a.lineTo(pts[i][0] * k, pts[i][1] * k);
        a.closePath();
        g.setColor(Color.WHITE);
        g.fill(a);
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke((float) (1.2 * k)));
        g.draw(a);
    }

    static void outlinedIcon(Graphics2D g, String icon, int s) {
        int b = (int) (s * 0.75), o = (s - b) / 2;
        BufferedImage dark = new BufferedImage(b, b, BufferedImage.TYPE_INT_ARGB), light = new BufferedImage(b, b, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gd = dark.createGraphics();
        new DeskIcons(icon, b, Color.BLACK).paintIcon(null, gd, 0, 0);
        gd.dispose();
        Graphics2D gl = light.createGraphics();
        new DeskIcons(icon, b, Color.WHITE).paintIcon(null, gl, 0, 0);
        gl.dispose();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) g.drawImage(dark, o + dx, o + dy, null);
        g.drawImage(light, o, o, null);
    }
}
