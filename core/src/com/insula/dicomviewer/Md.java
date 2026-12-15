/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * The small part of Markdown used in release notes and the changelog, turned into simple HTML that both Swing
 * (JEditorPane) and Android (Html.fromHtml) show: headings, paragraphs, bullet lists, quotes, bold, italic, code, and
 * links. Everything else is shown as text, escaped.
 */
final class Md {
    private Md() { }

    static String toHtml(String md) {
        StringBuilder b = new StringBuilder();
        String[] lines = (md == null ? "" : md).replace("\r", "").split("\n");
        boolean list = false, para = false;
        for (String raw : lines) {
            String l = raw.trim();
            boolean item = l.startsWith("- ") || l.startsWith("* ") || l.matches("^\\d+\\.\\s.*");
            if (list && !item) { b.append("</ul>"); list = false; }
            if (l.isEmpty()) { if (para) { b.append("</p>"); para = false; } continue; }
            if (l.startsWith("#")) {
                if (para) { b.append("</p>"); para = false; }
                int level = 0;
                while (level < l.length() && l.charAt(level) == '#') level++;
                int h = Math.min(4, Math.max(2, level));
                b.append("<h").append(h).append('>').append(inline(l.substring(level).trim())).append("</h").append(h).append('>');
            } else if (item) {
                if (para) { b.append("</p>"); para = false; }
                if (!list) { b.append("<ul>"); list = true; }
                String t = l.startsWith("- ") || l.startsWith("* ") ? l.substring(2) : l.replaceFirst("^\\d+\\.\\s", "");
                b.append("<li>").append(inline(t)).append("</li>");
            } else if (l.startsWith(">")) {
                if (para) { b.append("</p>"); para = false; }
                b.append("<blockquote>").append(inline(l.substring(1).trim())).append("</blockquote>");
            } else {
                if (!para) { b.append("<p>"); para = true; } else b.append("<br>");
                b.append(inline(l));
            }
        }
        if (list) b.append("</ul>");
        if (para) b.append("</p>");
        return b.toString();
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /** Bold, italic, code, and [text](url) links inside one line. */
    static String inline(String s) {
        String t = esc(s);
        t = t.replaceAll("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)", "<a href=\"$2\">$1</a>");
        t = t.replaceAll("`([^`]+)`", "<code>$1</code>");
        t = t.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        t = t.replaceAll("(?<![*\\w])\\*([^*\\s][^*]*)\\*(?![*\\w])", "<i>$1</i>");
        t = t.replaceAll("(?<![\\w])_([^_\\s][^_]*)_(?![\\w])", "<i>$1</i>");
        return t;
    }

    /** Plain text without Markdown symbols (for places that can't show HTML). */
    static String toText(String md) {
        String s = (md == null ? "" : md).replace("\r", "");
        s = s.replaceAll("(?m)^#+\\s*", "").replaceAll("(?m)^>\\s?", "").replaceAll("(?m)^\\s*[-*]\\s", "• ");
        s = s.replaceAll("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)", "$1").replace("**", "").replace("`", "");
        return s.trim();
    }

    /**
     * The bullet points of one version's CHANGELOG section as HTML lines ("• …<br>"), each cut after its first
     * sentence past 60 characters; "" if the version isn't there. Bold group headings are kept as headings.
     */
    public static String whatsNew(String changelog, String version) {
        int a = changelog.indexOf("\n## " + version);
        if (a < 0) return "";
        int b = changelog.indexOf("\n## ", a + 4);
        String sec = changelog.substring(a, b < 0 ? changelog.length() : b);
        StringBuilder h = new StringBuilder();
        for (String line : sec.split("\n")) {
            if (line.startsWith("**") && line.endsWith("**")) { h.append("<br><b>").append(esc(line.substring(2, line.length() - 2))).append("</b><br>"); continue; }
            if (!line.startsWith("- ") || line.startsWith("- Tests")) continue;
            String raw = line.substring(2);
            int dot = raw.indexOf(". ", 60);
            if (dot > 0) raw = raw.substring(0, dot + 1);
            h.append("• ").append(inline(raw)).append("<br>");
        }
        String out = h.toString();
        return out.startsWith("<br>") ? out.substring(4) : out;
    }
}
