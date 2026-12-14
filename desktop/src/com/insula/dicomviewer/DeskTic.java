/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.geom.Path2D;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Time–intensity curve window: the curve, its peak, time to peak and area, and the values to copy or save as CSV. */
final class DeskTic {
    private DeskTic() { }

    static void show(Component parent, SliceProvider p, int current, Ann roi, String seriesName) {
        if (!Tic.isRegion(roi)) { DeskUi.info(parent, "Time–intensity curve", "Draw or select an ellipse, circle, rectangle, or freehand region on the image first (ROI tool), then choose this again."); return; }
        DeskUi.Busy b = new DeskUi.Busy(parent, "Measuring every frame…");
        b.setVisible(true);
        DeskActions.bg(() -> {
            Tic.Curve c = null;
            String err = null;
            try { c = Tic.compute(p, current, roi, (d, t) -> b.setMessage("Measuring frame " + d + " of " + t, d * 100 / Math.max(1, t))); }
            catch (Exception e) { err = e.getMessage(); }
            Tic.Curve fc = c;
            String fe = err;
            DeskActions.ui(() -> {
                b.close();
                if (fe != null) { DeskUi.info(parent, "Time–intensity curve", fe); return; }
                open(parent, fc, seriesName);
            });
        });
    }

    static void open(Component parent, Tic.Curve c, String seriesName) {
        JDialog d = new JDialog(DeskUi.owner(parent), "Time–intensity curve", Dialog.ModalityType.MODELESS);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(DeskUi.BAR);
        root.setBorder(new EmptyBorder(14, 16, 14, 16));
        JPanel head = DeskUi.col();
        head.add(DeskUi.title(seriesName, 15));
        head.add(DeskUi.label(c.summary(), 12.5f, DeskUi.SUB));
        root.add(head, BorderLayout.NORTH);
        root.add(new Chart(c), BorderLayout.CENTER);
        JPanel btns = DeskUi.row(8);
        btns.add(new DeskUi.Btn("Copy values", "copy", DeskUi.Btn.NORMAL, e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(c.csv()), null);
            DeskUi.toast(d, "Copied as comma-separated values.");
        }));
        btns.add(new DeskUi.Btn("Save CSV…", "save", DeskUi.Btn.PRIMARY, e -> {
            try { DeskActions.saveBytes(d, c.csv().getBytes("UTF-8"), "time-intensity.csv"); } catch (Exception ignored) { }
        }));
        root.add(btns, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.setSize(720, 460);
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    static final class Chart extends JComponent {
        final Tic.Curve c;
        Chart(Tic.Curve c) { this.c = c; setPreferredSize(new Dimension(640, 320)); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int w = getWidth(), h = getHeight(), l = 64, r = 16, t = 12, b = 40;
            g.setColor(DeskUi.BG);
            g.fillRoundRect(0, 0, w, h, 12, 12);
            double t0 = c.t[0], t1 = c.t[c.t.length - 1], v0 = Double.MAX_VALUE, v1 = -Double.MAX_VALUE;
            for (double v : c.v) if (!Double.isNaN(v)) { v0 = Math.min(v0, v); v1 = Math.max(v1, v); }
            if (v1 - v0 < 1e-9) { v0 -= 1; v1 += 1; }
            double pad = (v1 - v0) * 0.08; v0 -= pad; v1 += pad;
            if (t1 - t0 < 1e-9) t1 = t0 + 1;
            g.setFont(DeskUi.font(11f, Font.PLAIN));
            FontMetrics fm = g.getFontMetrics();
            for (int k = 0; k <= 4; k++) {
                double v = v0 + (v1 - v0) * k / 4;
                int y = (int) (h - b - (h - t - b) * k / 4.0);
                g.setColor(new Color(255, 255, 255, 22));
                g.drawLine(l, y, w - r, y);
                g.setColor(DeskUi.SUB);
                String s = Measure.fmtVal(Math.round(v * 10) / 10.0);
                g.drawString(s, l - 8 - fm.stringWidth(s), y + 4);
            }
            for (int k = 0; k <= 5; k++) {
                double tt = t0 + (t1 - t0) * k / 5;
                int x = (int) (l + (w - l - r) * k / 5.0);
                String s = Measure.fmtVal(Math.round(tt * 10) / 10.0);
                g.setColor(DeskUi.SUB);
                g.drawString(s, x - fm.stringWidth(s) / 2, h - b + 16);
            }
            g.drawString(c.timeLabel, (w - fm.stringWidth(c.timeLabel)) / 2, h - 6);
            String yl = "Mean" + (c.valueUnit.isEmpty() ? "" : " (" + c.valueUnit + ")");
            Graphics2D gr = (Graphics2D) g.create();
            gr.rotate(-Math.PI / 2);
            gr.drawString(yl, -(h + fm.stringWidth(yl)) / 2, 14);
            gr.dispose();
            Path2D.Double path = new Path2D.Double();
            boolean started = false;
            for (int k = 0; k < c.t.length; k++) {
                if (Double.isNaN(c.v[k])) continue;
                double x = l + (w - l - r) * (c.t[k] - t0) / (t1 - t0), y = h - b - (h - t - b) * (c.v[k] - v0) / (v1 - v0);
                if (!started) { path.moveTo(x, y); started = true; } else path.lineTo(x, y);
            }
            g.setColor(DeskUi.ACCENT);
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(path);
            if (c.t.length <= 120) for (int k = 0; k < c.t.length; k++) {
                if (Double.isNaN(c.v[k])) continue;
                double x = l + (w - l - r) * (c.t[k] - t0) / (t1 - t0), y = h - b - (h - t - b) * (c.v[k] - v0) / (v1 - v0);
                g.fillOval((int) x - 3, (int) y - 3, 6, 6);
            }
            g.dispose();
        }
    }
}
