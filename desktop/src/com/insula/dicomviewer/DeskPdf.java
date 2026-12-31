/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** A minimal PDF writer: A4 pages with lines of text and one JPEG image each (no external libraries). */
final class DeskPdf {
    static final class Page {
        final List<String> lines = new ArrayList<>();
        BufferedImage image;
        String footer = "";
    }

    final List<Page> pages = new ArrayList<>();

    static byte[] jpeg(BufferedImage img) throws IOException {
        BufferedImage rgb = img;
        if (img.getType() != BufferedImage.TYPE_INT_RGB) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            rgb.getGraphics().drawImage(img, 0, 0, null);
        }
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("jpeg");
        ImageWriter w = it.next();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bo)) {
            w.setOutput(out);
            ImageWriteParam p = w.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.92f);
            w.write(null, new IIOImage(rgb, null, null), p);
        }
        w.dispose();
        return bo.toByteArray();
    }

    /** PDF strings in WinAnsi (lines with other characters are drawn as a picture). */
    static String str(String s) {
        StringBuilder b = new StringBuilder("(");
        for (char c : s.toCharArray()) {
            if (c == '(' || c == ')' || c == '\\') b.append('\\').append(c);
            else if (c == '—' || c == '–') b.append('-');
            else if (c < 32 || c > 255) b.append(' ');
            else b.append(c);
        }
        return b.append(')').toString();
    }

    static boolean plain(List<String> lines) { for (String l : lines) for (char c : l.toCharArray()) if (c > 255 && c != '—' && c != '–') return false; return true; }

    /** Lines in a script the built-in PDF font doesn't have (Hindi, Arabic, Chinese…), as a picture: a name must never turn into question marks. */
    static BufferedImage drawn(List<String> lines) {
        final int s = 3;
        BufferedImage b = new BufferedImage(523 * s, 14 * s * lines.size() + 4 * s, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = b.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, b.getWidth(), b.getHeight());
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(java.awt.Color.BLACK);
        g.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 10 * s));
        for (int i = 0; i < lines.size(); i++) g.drawString(lines.get(i), 0, (14 * i + 10) * s);
        g.dispose();
        return b;
    }

    void write(File f) throws IOException {
        final float W = 595, H = 842;
        List<byte[]> objs = new ArrayList<>();
        // 1 catalog, 2 pages, 3 font; then per page: page, content, image, and the lines as a picture where the font lacks them
        int n = pages.size();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < n; i++) kids.append(4 + i * 4).append(" 0 R ");
        objs.add("<< /Type /Catalog /Pages 2 0 R >>".getBytes(StandardCharsets.ISO_8859_1));
        objs.add(("<< /Type /Pages /Kids [" + kids + "] /Count " + n + " >>").getBytes(StandardCharsets.ISO_8859_1));
        objs.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>".getBytes(StandardCharsets.ISO_8859_1));
        for (int i = 0; i < n; i++) {
            Page p = pages.get(i);
            int pageId = 4 + i * 4, contentId = pageId + 1, imgId = pageId + 2, headId = pageId + 3;
            BufferedImage head = plain(p.lines) ? null : drawn(p.lines);
            StringBuilder c = new StringBuilder();
            float y = H - 40;
            c.append("BT /F1 10 Tf 36 ").append(fmt(y)).append(" Td 14 TL\n");
            if (head == null) for (String l : p.lines) c.append(str(l)).append(" Tj T*\n");
            c.append("ET\n");
            if (head != null) c.append("q 523 0 0 ").append(fmt(head.getHeight() / 3f)).append(" 36 ").append(fmt(y + 10 - head.getHeight() / 3f)).append(" cm /Im1 Do Q\n");
            y -= 14 * p.lines.size() + 8;
            byte[] jpg = p.image == null ? null : jpeg(p.image);
            if (p.image != null) {
                float maxW = 523, maxH = y - 50;
                float s = Math.min(maxW / p.image.getWidth(), maxH / p.image.getHeight());
                float iw = p.image.getWidth() * s, ih = p.image.getHeight() * s;
                c.append("q ").append(fmt(iw)).append(" 0 0 ").append(fmt(ih)).append(' ').append(fmt(36 + (maxW - iw) / 2)).append(' ').append(fmt(y - ih)).append(" cm /Im0 Do Q\n");
            }
            c.append("BT /F1 8 Tf 36 22 Td ").append(str(p.footer)).append(" Tj ET\n");
            byte[] content = c.toString().getBytes(StandardCharsets.ISO_8859_1);
            objs.add(("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + fmt(W) + " " + fmt(H) + "] /Resources << /Font << /F1 3 0 R >>"
                    + (jpg != null || head != null ? " /XObject <<" + (jpg != null ? " /Im0 " + imgId + " 0 R" : "") + (head != null ? " /Im1 " + headId + " 0 R" : "") + " >>" : "") + " >> /Contents " + contentId + " 0 R >>").getBytes(StandardCharsets.ISO_8859_1));
            objs.add(stream("<< /Length " + content.length + " >>", content));
            objs.add(picture(p.image, jpg));
            objs.add(picture(head, head == null ? null : jpeg(head)));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("%PDF-1.4\n%âãÏÓ\n".getBytes(StandardCharsets.ISO_8859_1));
        long[] off = new long[objs.size()];
        for (int i = 0; i < objs.size(); i++) {
            off[i] = out.size();
            out.write(((i + 1) + " 0 obj\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(objs.get(i));
            out.write("\nendobj\n".getBytes(StandardCharsets.ISO_8859_1));
        }
        long xref = out.size();
        StringBuilder x = new StringBuilder("xref\n0 " + (objs.size() + 1) + "\n0000000000 65535 f \n");
        for (long o : off) x.append(String.format("%010d 00000 n \n", o));
        x.append("trailer\n<< /Size ").append(objs.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        out.write(x.toString().getBytes(StandardCharsets.ISO_8859_1));
        try (FileOutputStream fo = new FileOutputStream(f)) { out.writeTo(fo); }
    }

    static byte[] picture(BufferedImage b, byte[] jpg) throws IOException {
        if (jpg == null) return "<< >>".getBytes(StandardCharsets.ISO_8859_1);
        return stream("<< /Type /XObject /Subtype /Image /Width " + b.getWidth() + " /Height " + b.getHeight()
                + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpg.length + " >>", jpg);
    }

    static byte[] stream(String dict, byte[] data) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write((dict + "\nstream\n").getBytes(StandardCharsets.ISO_8859_1));
        b.write(data);
        b.write("\nendstream".getBytes(StandardCharsets.ISO_8859_1));
        return b.toByteArray();
    }

    static String fmt(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
}
