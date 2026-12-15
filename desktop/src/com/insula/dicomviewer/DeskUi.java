/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;

/** Desktop theme and components: the same dark palette and icons as the Android app, drawn identically on every system. */
final class DeskUi {
    static final Color CANVAS = Color.BLACK, BG = new Color(0x19191A), BAR = new Color(0x28282A), CARD = new Color(0x303033),
            LINE = new Color(0x444448), BTN = new Color(0x3A3A3E), BTN_HOVER = new Color(0x46464B), BTN_ON = new Color(0x1976D2),
            ACCENT = new Color(0x2196F3), VALUE = new Color(0x42A5F5), TEXT = new Color(0xF1F1F2), SUB = new Color(0xB4B4B8),
            WARN = new Color(0xFFC266), GOOD = new Color(0x81C784), BAD = new Color(0xE57373);
    static final Color[] PLANE = {new Color(0xEF5350), new Color(0x66BB6A), new Color(0xFFCA28), new Color(0x42A5F5)};
    static String family = Font.SANS_SERIF;

    /** Sets up fonts and dark defaults for standard Swing parts (menus, dialogs, text fields). */
    static void install() {
        System.setProperty("awt.useSystemAAFontSettings", "lcd");
        System.setProperty("swing.aatext", "true");
        if (DeskPlatform.isMac()) System.setProperty("apple.laf.useScreenMenuBar", "true");
        String[] want = DeskPlatform.isWindows() ? new String[]{"Segoe UI", "Tahoma"} : DeskPlatform.isMac()
                ? new String[]{"SF Pro Text", "Helvetica Neue", "Helvetica"} : new String[]{"Inter", "Cantarell", "Noto Sans", "Ubuntu", "DejaVu Sans"};
        java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String w : want) if (have.contains(w)) { family = w; break; }
        try { UIManager.setLookAndFeel("javax.swing.plaf.metal.MetalLookAndFeel"); } catch (Exception ignored) { }
        Font f = font(13.5f, Font.PLAIN);
        Object[] kv = {
                "Panel.background", BG, "Label.foreground", TEXT, "Label.font", f,
                "OptionPane.background", BAR, "OptionPane.messageForeground", TEXT, "OptionPane.messageFont", f, "OptionPane.buttonFont", f,
                "Button.background", BTN, "Button.foreground", TEXT, "Button.font", f, "Button.select", BTN_HOVER, "Button.focus", ACCENT,
                "Button.border", BorderFactory.createEmptyBorder(7, 16, 7, 16),
                "TextField.background", CARD, "TextField.foreground", TEXT, "TextField.caretForeground", TEXT, "TextField.font", f,
                "TextField.selectionBackground", BTN_ON, "TextField.selectionForeground", Color.WHITE, "TextField.inactiveForeground", SUB,
                "TextField.border", BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(6, 8, 6, 8)),
                "PasswordField.background", CARD, "PasswordField.foreground", TEXT, "PasswordField.caretForeground", TEXT, "PasswordField.font", f,
                "PasswordField.border", BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(6, 8, 6, 8)),
                "TextArea.background", CARD, "TextArea.foreground", TEXT, "TextArea.font", f, "TextArea.caretForeground", TEXT,
                "ComboBox.background", CARD, "ComboBox.foreground", TEXT, "ComboBox.font", f, "ComboBox.selectionBackground", BTN_ON,
                "ComboBox.selectionForeground", Color.WHITE, "ComboBox.buttonBackground", CARD, "ComboBox.disabledForeground", SUB,
                "CheckBox.background", BAR, "CheckBox.foreground", TEXT, "CheckBox.font", f,
                "RadioButton.background", BAR, "RadioButton.foreground", TEXT, "RadioButton.font", f,
                "PopupMenu.background", CARD, "PopupMenu.border", BorderFactory.createLineBorder(LINE),
                "MenuItem.background", CARD, "MenuItem.foreground", TEXT, "MenuItem.font", f, "MenuItem.selectionBackground", BTN_ON,
                "MenuItem.selectionForeground", Color.WHITE, "MenuItem.acceleratorForeground", SUB, "MenuItem.border", new EmptyBorder(6, 10, 6, 14),
                "Menu.background", CARD, "Menu.foreground", TEXT, "Menu.font", f, "Menu.selectionBackground", BTN_ON, "Menu.selectionForeground", Color.WHITE,
                "CheckBoxMenuItem.background", CARD, "CheckBoxMenuItem.foreground", TEXT, "CheckBoxMenuItem.font", f,
                "CheckBoxMenuItem.selectionBackground", BTN_ON, "CheckBoxMenuItem.selectionForeground", Color.WHITE,
                "Separator.foreground", LINE, "Separator.background", CARD,
                "ToolTip.background", new Color(0x3C3C40), "ToolTip.foreground", TEXT, "ToolTip.font", font(12.5f, Font.PLAIN),
                "ToolTip.border", BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(4, 8, 4, 8)),
                "ScrollPane.background", BG, "Viewport.background", BG, "ScrollPane.border", BorderFactory.createEmptyBorder(),
                "ProgressBar.foreground", ACCENT, "ProgressBar.background", CARD, "ProgressBar.border", BorderFactory.createEmptyBorder(),
                "Slider.background", BAR, "Slider.foreground", ACCENT, "Spinner.background", CARD, "Spinner.foreground", TEXT, "Spinner.font", f,
                "List.background", CARD, "List.foreground", TEXT, "List.font", f, "List.selectionBackground", BTN_ON, "List.selectionForeground", Color.WHITE,
                "Table.background", CARD, "Table.foreground", TEXT, "Table.font", f, "Table.gridColor", LINE, "Table.selectionBackground", BTN_ON,
                "Table.selectionForeground", Color.WHITE, "TableHeader.background", BAR, "TableHeader.foreground", SUB, "TableHeader.font", font(12.5f, Font.BOLD),
                "TabbedPane.background", BAR, "TabbedPane.foreground", TEXT, "TabbedPane.font", f, "TabbedPane.selected", CARD,
                "FileChooser.listViewBackground", CARD, "TitledBorder.titleColor", SUB, "Viewport.foreground", TEXT,
        };
        for (int i = 0; i < kv.length; i += 2) UIManager.put(kv[i], kv[i + 1]);
        ToolTipManager.sharedInstance().setInitialDelay(450);
        UIManager.put("ComboBoxUI", DarkCombo.class.getName());
        UIManager.put("CheckBox.icon", new CheckIcon(false));
        UIManager.put("CheckBoxMenuItem.checkIcon", new CheckIcon(true));
        UIManager.put("CheckBox.focus", new Color(0, 0, 0, 0));
        UIManager.put("MenuBar.background", BAR);
        UIManager.put("MenuBar.border", BorderFactory.createEmptyBorder());
        UIManager.put("ComboBox.border", BorderFactory.createEmptyBorder());
        UIManager.put("PopupMenu.border", BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(4, 0, 4, 0)));
    }

    static Font font(float size, int style) { return new Font(family, style, Math.round(size)).deriveFont(style, size); }

    static JLabel label(String t, float size, Color c) { JLabel l = new JLabel(t); l.setFont(font(size, Font.PLAIN)); l.setForeground(c); return l; }

    static JLabel title(String t, float size) { JLabel l = new JLabel(t); l.setFont(font(size, Font.BOLD)); l.setForeground(TEXT); return l; }

    static Icon icon(String name, int size, Color c) { return new DeskIcons(name, size, c); }

    static void aa(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    }

    /**
     * A button drawn by the app: icon and/or text, rounded, with hover, pressed, and on states.
     * Kinds: PRIMARY (filled accent), NORMAL (grey), GHOST (transparent until hovered), TOOL (icon above a small label).
     */
    static class Btn extends JComponent {
        static final int PRIMARY = 0, NORMAL = 1, GHOST = 2, TOOL = 3;
        String text, iconName;
        final int kind;
        boolean on, hover, down, compact;
        Color iconColor = TEXT;
        ActionListener action;

        Btn(String text, String iconName, int kind, ActionListener a) {
            this.text = text; this.iconName = iconName; this.kind = kind; this.action = a;
            setFont(font(kind == TOOL ? 11.5f : 13.5f, kind == PRIMARY ? Font.BOLD : Font.PLAIN));
            setFocusable(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; down = false; repaint(); }
                public void mousePressed(MouseEvent e) { if (isEnabled() && SwingUtilities.isLeftMouseButton(e)) { down = true; repaint(); } }
                public void mouseReleased(MouseEvent e) {
                    boolean fire = down && hover && isEnabled();
                    down = false; repaint();
                    if (fire && action != null) action.actionPerformed(new ActionEvent(Btn.this, ActionEvent.ACTION_PERFORMED, text == null ? iconName : text));
                }
            });
        }

        Btn tip(String t) { setToolTipText(t); return this; }
        void setOn(boolean v) { if (on != v) { on = v; repaint(); } }
        void setText(String t) { text = t; revalidate(); repaint(); }
        void setIcon(String n) { iconName = n; repaint(); }

        public Dimension getPreferredSize() {
            if (isPreferredSizeSet()) return super.getPreferredSize();
            FontMetrics fm = getFontMetrics(getFont());
            if (kind == TOOL) return compact ? new Dimension(42, 54) : new Dimension(Math.max(48, (text == null ? 0 : fm.stringWidth(text)) + 14), 54);
            int w = 0;
            if (iconName != null) w += 20;
            if (text != null && !text.isEmpty()) w += (iconName != null ? 8 : 0) + fm.stringWidth(text);
            return new Dimension(w + (text == null || text.isEmpty() ? 16 : 30), 36);
        }
        public Dimension getMaximumSize() { return getPreferredSize(); }

        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            int w = getWidth(), h = getHeight();
            if (kind == TOOL) {
                toolBox(g, 0, w, h, on, hover, down, isEnabled());
                toolContent(g, this, iconName, text, 0, w, h, on || hover, compact, iconColor, isEnabled());
                g.dispose();
                return;
            }
            Color bg = null;
            if (kind == PRIMARY) bg = !isEnabled() ? new Color(0x2C3E52) : down ? BTN_ON.darker() : hover ? new Color(0x2A86E0) : BTN_ON;
            else if (on) bg = BTN_ON;
            else if (kind == NORMAL) bg = down ? CARD : hover ? BTN_HOVER : BTN;
            else if (hover || down) bg = down ? CARD : BTN;
            if (bg != null) { g.setColor(bg); g.fill(new RoundRectangle2D.Float(0, 0, w, h, 12, 12)); }
            Color fg = isEnabled() ? (kind == TOOL && !on && !hover ? SUB : isForegroundSet() && !on ? getForeground() : TEXT) : LINE;
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            if (kind == TOOL) {
                if (iconName != null) new DeskIcons(iconName, 22, isEnabled() ? (on || hover ? TEXT : iconColor) : LINE).paintIcon(this, g, (w - 22) / 2, compact ? (h - 22) / 2 : 7);
                if (text != null && !compact) { g.setColor(fg); g.drawString(text, (w - fm.stringWidth(text)) / 2, h - 9); }
            } else {
                int tw = text == null || text.isEmpty() ? 0 : fm.stringWidth(text);
                int cw = (iconName != null ? 20 : 0) + (iconName != null && tw > 0 ? 8 : 0) + tw, x = (w - cw) / 2;
                if (iconName != null) { new DeskIcons(iconName, 20, isEnabled() ? (on || kind == PRIMARY ? TEXT : iconColor) : LINE).paintIcon(this, g, x, (h - 20) / 2); x += 28; }
                if (tw > 0) { g.setColor(fg); g.drawString(text, x, (h - fm.getHeight()) / 2 + fm.getAscent()); }
            }
            g.dispose();
        }
    }

    // ---------------- toolbar buttons: one look everywhere ----------------
    static final Color TOOL_FILL = new Color(0x2E2E32), TOOL_EDGE = new Color(0x4A4A50), TOOL_EDGE_HOVER = new Color(0x606068);

    /** The outlined, lightly filled box of a toolbar button (x0..x0+w), so every tool reads as a button before it's touched. */
    static java.awt.geom.RoundRectangle2D toolShape(int x0, int w, int h) { return new RoundRectangle2D.Float(x0 + 2.5f, 3.5f, w - 5, h - 7, 12, 12); }

    static void toolBox(Graphics2D g, int x0, int w, int h, boolean on, boolean hover, boolean down, boolean enabled) {
        java.awt.geom.RoundRectangle2D box = toolShape(x0, w, h);
        g.setColor(on ? (down ? BTN_ON.darker() : BTN_ON) : down ? CARD : hover && enabled ? BTN_HOVER : TOOL_FILL);
        g.fill(box);
        g.setColor(on ? BTN_ON : hover && enabled ? TOOL_EDGE_HOVER : TOOL_EDGE);
        g.setStroke(new BasicStroke(1f));
        g.draw(box);
    }

    /** Icon above its label, centred as one block inside the box (or the icon alone when compact). */
    static void toolContent(Graphics2D g, Component c, String icon, String text, int x0, int w, int h, boolean lit, boolean compact, Color iconColor, boolean enabled) {
        g.setFont(font(11.5f, Font.PLAIN));
        FontMetrics fm = g.getFontMetrics();
        boolean label = text != null && !compact;
        int block = 22 + (label ? 3 + fm.getAscent() + fm.getDescent() : 0);
        int top = 3 + (h - 6 - block) / 2;
        if (icon != null) new DeskIcons(icon, 22, enabled ? (lit ? TEXT : iconColor) : LINE).paintIcon(c, g, x0 + (w - 22) / 2, top);
        if (label) {
            g.setColor(enabled ? (lit ? TEXT : SUB) : LINE);
            g.drawString(text, x0 + (w - fm.stringWidth(text)) / 2f, top + 22 + 3 + fm.getAscent());
        }
    }

    static Btn btn(String text, String icon, ActionListener a) { return new Btn(text, icon, Btn.NORMAL, a); }
    static Btn primary(String text, String icon, ActionListener a) { return new Btn(text, icon, Btn.PRIMARY, a); }
    static Btn ghost(String icon, String tip, ActionListener a) { return new Btn(null, icon, Btn.GHOST, a).tip(tip); }
    static Btn tool(String text, String icon, String tip, ActionListener a) { return new Btn(text, icon, Btn.TOOL, a).tip(tip); }

    /** A rounded check box (or a plain tick in menus). */
    static final class CheckIcon implements Icon {
        final boolean menu;
        CheckIcon(boolean menu) { this.menu = menu; }
        public int getIconWidth() { return 18; }
        public int getIconHeight() { return 18; }
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            boolean on = c instanceof AbstractButton && ((AbstractButton) c).isSelected();
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            if (!menu) {
                g.setColor(on ? BTN_ON : CARD);
                g.fillRoundRect(x + 1, y + 1, 16, 16, 6, 6);
                g.setColor(on ? BTN_ON : SUB);
                g.drawRoundRect(x + 1, y + 1, 15, 15, 6, 6);
            }
            if (on) {
                g.setColor(menu ? VALUE : Color.WHITE);
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawPolyline(new int[]{x + 5, x + 8, x + 13}, new int[]{y + 9, y + 12, y + 6}, 3);
            }
            g.dispose();
        }
    }

    /** Dark, rounded combo boxes with a chevron and a dark list. */
    public static final class DarkCombo extends javax.swing.plaf.basic.BasicComboBoxUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new DarkCombo(); }
        @Override public void installUI(JComponent c) {
            super.installUI(c);
            c.setOpaque(false);
            c.setBorder(new EmptyBorder(3, 10, 3, 4));
            c.setFont(font(13.5f, Font.PLAIN));
            c.setForeground(TEXT);
            c.setBackground(CARD);
        }
        @Override protected JButton createArrowButton() {
            JButton b = new JButton(icon("chevron", 16, SUB));
            b.setBorder(new EmptyBorder(0, 4, 0, 6));
            b.setContentAreaFilled(false);
            b.setFocusable(false);
            b.setOpaque(false);
            return b;
        }
        @Override public void paint(Graphics g0, JComponent c) {
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            g.setColor(comboBox.isEnabled() ? CARD : BAR);
            g.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 10, 10);
            g.setColor(LINE);
            g.drawRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 10, 10);
            g.dispose();
            super.paint(g0, c);
        }
        @Override public void paintCurrentValueBackground(Graphics g, Rectangle b, boolean hasFocus) { }
        @Override public void paintCurrentValue(Graphics g, Rectangle bounds, boolean hasFocus) {
            Object v = comboBox.getSelectedItem();
            g.setFont(comboBox.getFont());
            g.setColor(comboBox.isEnabled() ? TEXT : SUB);
            FontMetrics fm = g.getFontMetrics();
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.drawString(v == null ? "" : v.toString(), bounds.x, bounds.y + (bounds.height - fm.getHeight()) / 2 + fm.getAscent());
        }
        @Override protected ListCellRenderer<Object> createRenderer() {
            return new DefaultListCellRenderer() {
                public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean f) {
                    JLabel r = (JLabel) super.getListCellRendererComponent(l, v, i, sel, false);
                    r.setBorder(new EmptyBorder(6, 10, 6, 10));
                    r.setBackground(sel ? BTN_ON : CARD);
                    r.setForeground(sel ? Color.WHITE : TEXT);
                    r.setFont(font(13.5f, Font.PLAIN));
                    return r;
                }
            };
        }
        @Override public Dimension getMinimumSize(JComponent c) { Dimension d = super.getMinimumSize(c); return new Dimension(d.width + 8, Math.max(32, d.height)); }
        @Override public Dimension getPreferredSize(JComponent c) { Dimension d = super.getPreferredSize(c); return new Dimension(d.width + 8, Math.max(32, d.height)); }
    }

    /** A panel with a rounded, filled background. */
    static class Card extends JPanel {
        Color fill;
        int radius;
        Card(LayoutManager l, Color fill, int radius) { super(l); this.fill = fill; this.radius = radius; setOpaque(false); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            g.setColor(fill);
            g.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), radius, radius));
            g.dispose();
        }
    }

    /** A FlowLayout that wraps onto new lines and reports the height it needs. */
    static final class WrapLayout extends FlowLayout {
        WrapLayout(int hgap, int vgap) { super(FlowLayout.LEFT, hgap, vgap); }
        public Dimension preferredLayoutSize(Container t) { return size(t, true); }
        public Dimension minimumLayoutSize(Container t) { Dimension d = size(t, false); d.width -= getHgap() + 1; return d; }
        Dimension size(Container t, boolean pref) {
            synchronized (t.getTreeLock()) {
                int tw = t.getSize().width;
                Container c = t;
                while (tw == 0 && c.getParent() != null) { c = c.getParent(); tw = c.getSize().width; }
                if (tw == 0) tw = 520;
                Insets in = t.getInsets();
                int max = tw - in.left - in.right - getHgap() * 2;
                Dimension d = new Dimension(0, 0);
                int rw = 0, rh = 0;
                for (Component m : t.getComponents()) {
                    if (!m.isVisible()) continue;
                    Dimension s = pref ? m.getPreferredSize() : m.getMinimumSize();
                    if (rw + s.width > max && rw > 0) { d.width = Math.max(d.width, rw); d.height += rh + getVgap(); rw = 0; rh = 0; }
                    rw += s.width + getHgap();
                    rh = Math.max(rh, s.height);
                }
                d.width = Math.max(d.width, rw);
                d.height += rh + getVgap() * 2 + in.top + in.bottom;
                d.width += in.left + in.right + getHgap() * 2;
                return d;
            }
        }
    }

    /** A small rounded chip that can be on (filled blue) or off. */
    static Btn chip(String text, boolean on, ActionListener a) {
        Btn b = new Btn(text, null, Btn.NORMAL, a) {
            public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); return new Dimension(d.width - 6, 30); }
        };
        b.setFont(font(13f, Font.PLAIN));
        b.setOn(on);
        return b;
    }

    /** A labelled slider with its value shown on the right; onChange runs as it moves. */
    static JComponent slider(String label, int min, int max, int value, String unit, java.util.function.IntConsumer onChange) {
        JPanel p = new JPanel(new BorderLayout(0, 2));
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(6, 0, 4, 0));
        JLabel name = label(label, 13.5f, TEXT), val = label(value + (unit.isEmpty() ? "" : " " + unit), 13.5f, VALUE);
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(name, BorderLayout.WEST);
        top.add(val, BorderLayout.EAST);
        p.add(top, BorderLayout.NORTH);
        JSlider s = new JSlider(min, max, Math.max(min, Math.min(max, value)));
        s.setOpaque(false);
        s.setFocusable(false);
        s.setUI(new javax.swing.plaf.basic.BasicSliderUI(s) {
            public void paintTrack(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                int y = trackRect.y + trackRect.height / 2 - 2;
                g.setColor(LINE); g.fillRoundRect(trackRect.x, y, trackRect.width, 4, 4, 4);
                g.setColor(ACCENT); g.fillRoundRect(trackRect.x, y, thumbRect.x + thumbRect.width / 2 - trackRect.x, 4, 4, 4);
                g.dispose();
            }
            public void paintThumb(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                int d = 14, x = thumbRect.x + (thumbRect.width - d) / 2, y = thumbRect.y + (thumbRect.height - d) / 2;
                g.setColor(Color.WHITE); g.fillOval(x, y, d, d);
                g.dispose();
            }
            public void paintFocus(Graphics g) { }
            protected Dimension getThumbSize() { return new Dimension(16, 16); }
        });
        s.addChangeListener(e -> { val.setText(s.getValue() + (unit.isEmpty() ? "" : " " + unit)); onChange.accept(s.getValue()); });
        p.add(s, BorderLayout.CENTER);
        return p;
    }

    /** An on/off switch. */
    static final class Toggle extends JComponent {
        boolean on;
        java.util.function.Consumer<Boolean> change;
        Toggle(boolean on, java.util.function.Consumer<Boolean> change) {
            this.on = on; this.change = change;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { setOn(!Toggle.this.on, true); } });
        }
        void setOn(boolean v, boolean notify) { on = v; repaint(); if (notify && change != null) change.accept(v); }
        public Dimension getPreferredSize() { return new Dimension(42, 24); }
        public Dimension getMaximumSize() { return getPreferredSize(); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            int y = (getHeight() - 22) / 2;
            g.setColor(on ? BTN_ON : LINE); g.fillRoundRect(0, y, 40, 22, 22, 22);
            g.setColor(Color.WHITE); g.fillOval(on ? 20 : 2, y + 2, 18, 18);
            g.dispose();
        }
    }

    /** A settings row: title, optional description, and a control on the right. */
    static JComponent settingRow(String title, String desc, JComponent control) {
        JPanel r = new JPanel(new BorderLayout(16, 0));
        r.setOpaque(false);
        r.setBorder(new EmptyBorder(8, 0, 8, 0));
        JPanel c = col();
        c.add(label(title, 14.5f, TEXT));
        if (desc != null && !desc.isEmpty()) {
            JLabel d = new JLabel("<html><div style='width:380px'>" + esc(desc) + "</div></html>");
            d.setFont(font(12.5f, Font.PLAIN));
            d.setForeground(SUB);
            c.add(d);
        }
        r.add(c, BorderLayout.CENTER);
        if (control != null) { JPanel w = new JPanel(new GridBagLayout()); w.setOpaque(false); w.add(control); r.add(w, BorderLayout.EAST); }
        r.setAlignmentX(0);
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, r.getPreferredSize().height));
        return r;
    }

    /** A section heading for panels and settings. */
    static JLabel heading(String t) {
        JLabel l = label(t.toUpperCase(java.util.Locale.getDefault()), 12f, SUB);
        l.setFont(font(12f, Font.BOLD));
        l.setBorder(new EmptyBorder(16, 0, 4, 0));
        l.setAlignmentX(0);
        return l;
    }

    static JPanel row(int gap) { JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0)); p.setOpaque(false); return p; }

    static JPanel col() { JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS)); p.setOpaque(false); return p; }

    /** A scroll pane with thin, rounded dark scrollbars. */
    /** Holds content in a scroll pane at the pane's width, so nothing is cut off on the right. */
    static final class Track extends JPanel implements Scrollable {
        Track(Component c) { super(new BorderLayout()); setOpaque(false); add(c, BorderLayout.CENTER); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 24; }
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(24, r.height - 48); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return getParent() instanceof JViewport && getParent().getHeight() > getPreferredSize().height; }
    }

    /**
     * A toolbar that sits at the right of the space it gets and scrolls sideways when the window is too narrow,
     * so it never covers the title next to it.
     */
    static JScrollPane toolbar(JComponent row) { return toolbar(row, FlowLayout.RIGHT); }

    static JScrollPane toolbar(JComponent row, int align) {
        JPanel view = new JPanel(new FlowLayout(align, 0, 0)) {
            { setOpaque(false); }
        };
        view.add(row);
        final class V extends JPanel implements Scrollable {
            V() { super(new BorderLayout()); setOpaque(false); add(view); }
            public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
            public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 40; }
            public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return r.width / 2; }
            public boolean getScrollableTracksViewportWidth() { return getParent() instanceof JViewport && getParent().getWidth() > getPreferredSize().width; }
            public boolean getScrollableTracksViewportHeight() { return true; }
        }
        JScrollPane qs = new JScrollPane(new V(), JScrollPane.VERTICAL_SCROLLBAR_NEVER, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        qs.setBorder(BorderFactory.createEmptyBorder());
        qs.getViewport().setOpaque(false);
        qs.setOpaque(false);
        qs.getHorizontalScrollBar().setUI(new ThinBar());
        qs.getHorizontalScrollBar().setPreferredSize(new Dimension(6, 6));
        qs.getHorizontalScrollBar().setOpaque(false);
        qs.setMinimumSize(new Dimension(100, row.getPreferredSize().height));
        // When the labels don't fit, show icons only (names stay in the tooltips) before scrolling sideways.
        // The full (labelled) width is measured with every tool invalidated: Swing caches a container's preferred
        // size, and reading the cached compact width as the labelled one made the bar flip between the two
        // forever at some window widths.
        final boolean[] state = {false};
        Runnable fit = () -> {
            java.util.List<Btn> tools = new java.util.ArrayList<>();
            collectTools(row, tools);
            for (Btn b : tools) { b.compact = false; b.invalidate(); }
            int full = row.getPreferredSize().width;
            boolean compact = full > qs.getWidth();
            for (Btn b : tools) { b.compact = compact; b.invalidate(); }
            if (compact != state[0]) { state[0] = compact; row.revalidate(); row.repaint(); }
            else row.validate();
        };
        qs.addComponentListener(new ComponentAdapter() { public void componentResized(ComponentEvent e) { fit.run(); } });
        // Labels can change (for example the loop speed), so check again when the row itself changes size.
        row.addComponentListener(new ComponentAdapter() { public void componentResized(ComponentEvent e) { SwingUtilities.invokeLater(fit); } });
        return qs;
    }

    static void collectTools(Container c, java.util.List<Btn> out) {
        for (Component k : c.getComponents()) {
            if (k instanceof Btn && ((Btn) k).kind == Btn.TOOL && ((Btn) k).iconName != null) out.add((Btn) k);
            else if (k instanceof Container) collectTools((Container) k, out);
        }
    }

    static JScrollPane scroll(Component c) {
        boolean wrap = !(c instanceof Scrollable);
        JScrollPane s = new JScrollPane(wrap ? new Track(c) : c);
        if (wrap) s.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.getViewport().setBackground(BG);
        s.getVerticalScrollBar().setUnitIncrement(24);
        s.getHorizontalScrollBar().setUnitIncrement(24);
        s.getVerticalScrollBar().setUI(new ThinBar());
        s.getHorizontalScrollBar().setUI(new ThinBar());
        s.getVerticalScrollBar().setPreferredSize(new Dimension(10, 10));
        s.getHorizontalScrollBar().setPreferredSize(new Dimension(10, 10));
        s.getVerticalScrollBar().setOpaque(false);
        return s;
    }

    static final class ThinBar extends BasicScrollBarUI {
        protected void configureScrollBarColors() { thumbColor = new Color(0x5A5A60); trackColor = BG; }
        protected JButton createDecreaseButton(int o) { return zero(); }
        protected JButton createIncreaseButton(int o) { return zero(); }
        static JButton zero() { JButton b = new JButton(); b.setPreferredSize(new Dimension(0, 0)); return b; }
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) { }
        protected void paintThumb(Graphics g0, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            g.setColor(isThumbRollover() ? new Color(0x7A7A80) : thumbColor);
            g.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 8, 8);
            g.dispose();
        }
    }

    static JTextField field(String placeholder) {
        JTextField f = new JTextField() {
            protected void paintComponent(Graphics g0) {
                super.paintComponent(g0);
                if (getText().isEmpty() && !isFocusOwner() && placeholder != null) {
                    Graphics2D g = (Graphics2D) g0.create();
                    aa(g);
                    g.setColor(SUB);
                    g.setFont(getFont());
                    Insets in = getInsets();
                    g.drawString(placeholder, in.left, (getHeight() - g.getFontMetrics().getHeight()) / 2 + g.getFontMetrics().getAscent());
                    g.dispose();
                }
            }
        };
        f.addFocusListener(new FocusAdapter() { public void focusGained(FocusEvent e) { f.repaint(); } public void focusLost(FocusEvent e) { f.repaint(); } });
        return f;
    }

    // ---------------- dialogs ----------------
    static Window owner(Component c) { return c == null ? null : c instanceof Window ? (Window) c : SwingUtilities.getWindowAncestor(c); }

    /**
     * A modal dialog in the app's style. buttons[0] is the main action (Enter); Escape or closing returns -1.
     * With no buttons, a single "Close" is shown.
     */
    static int dialog(Component parent, String title, JComponent body, String... buttons) {
        if (buttons.length == 0) buttons = new String[]{"Close"};
        final JDialog d = new JDialog(owner(parent), "Insula", Dialog.ModalityType.APPLICATION_MODAL);
        final int[] res = {-1};
        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(BAR);
        root.setBorder(new EmptyBorder(18, 22, 16, 22));
        if (title != null && !title.isEmpty()) root.add(title(title, 17), BorderLayout.NORTH);
        root.add(body, BorderLayout.CENTER);
        JPanel br = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        br.setOpaque(false);
        Btn main = null;
        for (int i = buttons.length - 1; i >= 0; i--) {
            final int k = i;
            Btn b = i == 0 ? primary(buttons[i], null, e -> { res[0] = k; d.dispose(); }) : btn(buttons[i], null, e -> { res[0] = k; d.dispose(); });
            if (i == 0) main = b;
            br.add(b);
        }
        root.add(br, BorderLayout.SOUTH);
        d.setContentPane(root);
        final Btn fm = main;
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.getRootPane().registerKeyboardAction(e -> {
            Component f = d.getFocusOwner();
            if (f instanceof JTextArea) return;
            res[0] = 0; d.dispose();
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.pack();
        Dimension s = d.getSize();
        d.setSize(Math.max(380, Math.min(s.width, 900)), Math.min(s.height, 760));
        d.setLocationRelativeTo(owner(parent));
        if (fm != null) fm.setOn(false);
        d.setVisible(true);
        return res[0];
    }

    /**
     * A short safety or privacy notice: one line, with "Read the full notice" for the details. With yes == null it
     * only informs (OK); otherwise it returns true if the user chose yes.
     */
    static boolean notice(Component parent, Notices.Notice n, String yes) {
        JPanel c = new JPanel(new BorderLayout(14, 0));
        c.setOpaque(false);
        c.add(new JLabel(icon("shield", 26, WARN)), BorderLayout.WEST);
        JPanel t = col();
        JLabel b = new JLabel("<html><div style='width:360px'>" + esc(n.brief) + "</div></html>");
        b.setFont(font(14f, Font.PLAIN));
        b.setForeground(TEXT);
        b.setAlignmentX(0);
        t.add(b);
        t.add(Box.createVerticalStrut(8));
        t.add(link("Read the full notice", () -> fullNotice(parent, n)));
        c.add(t, BorderLayout.CENTER);
        if (yes == null) { dialog(parent, n.title, c, "OK"); return true; }
        return dialog(parent, n.title, c, yes, "Cancel") == 0;
    }

    /** The full text of a notice, as a readable page. */
    static void fullNotice(Component parent, Notices.Notice n) {
        JPanel p = col();
        for (String para : n.full.split("\n\n")) {
            String[] lines = para.split("\n");
            boolean head = lines.length > 1 && !lines[0].startsWith("•") && lines[0].length() < 40;
            StringBuilder h = new StringBuilder("<html><div style='width:500px'>");
            for (int i = 0; i < lines.length; i++) {
                if (i == 0 && head) h.append("<b>").append(esc(lines[0])).append("</b><br>");
                else h.append(esc(lines[i])).append(i < lines.length - 1 ? "<br>" : "");
            }
            JLabel l = new JLabel(h.append("</div></html>").toString());
            l.setFont(font(14f, Font.PLAIN));
            l.setForeground(TEXT);
            l.setBorder(new EmptyBorder(0, 0, 12, 0));
            l.setAlignmentX(0);
            p.add(l);
        }
        JScrollPane sp = scroll(p);
        sp.getViewport().setBackground(BAR);
        sp.setPreferredSize(new Dimension(560, Math.min(520, p.getPreferredSize().height + 10)));
        dialog(parent, n.title, sp, "Close");
    }

    /** Text that looks and acts like a link. */
    static JLabel link(String text, Runnable r) {
        JLabel l = label(text + "  ›", 13.5f, VALUE);
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            public void mouseEntered(MouseEvent e) { l.setForeground(TEXT); }
            public void mouseExited(MouseEvent e) { l.setForeground(VALUE); }
            public void mouseClicked(MouseEvent e) { r.run(); }
        });
        return l;
    }

    static void info(Component parent, String title, String msg) { dialog(parent, title, (JComponent) wrap(msg), "OK"); }

    static boolean confirm(Component parent, String title, String msg, String yes) { return dialog(parent, title, (JComponent) wrap(msg), yes, "Cancel") == 0; }

    static String input(Component parent, String title, String msg, String initial) {
        JPanel p = col();
        if (msg != null && !msg.isEmpty()) { JComponent w = (JComponent) wrap(msg); w.setAlignmentX(0); p.add(w); p.add(Box.createVerticalStrut(8)); }
        JTextField f = field(null);
        f.setText(initial == null ? "" : initial);
        f.setAlignmentX(0);
        f.setColumns(28);
        p.add(f);
        SwingUtilities.invokeLater(() -> { f.requestFocusInWindow(); f.selectAll(); });
        return dialog(parent, title, p, "OK", "Cancel") == 0 ? f.getText().trim() : null;
    }

    /** A list of large rows with icons to pick one from (like the Android choice sheet). Returns the index or -1. */
    static int choose(Component parent, String title, String sub, String[] icons, String[] labels) {
        final JDialog d = new JDialog(owner(parent), "Insula", Dialog.ModalityType.APPLICATION_MODAL);
        final int[] res = {-1};
        JPanel root = col();
        root.setOpaque(true);
        root.setBackground(BAR);
        root.setBorder(new EmptyBorder(16, 12, 12, 12));
        JLabel t = title(title, 17);
        t.setBorder(new EmptyBorder(0, 10, sub == null ? 8 : 2, 0));
        t.setAlignmentX(0);
        root.add(t);
        if (sub != null) { JLabel s = label(sub, 13, SUB); s.setBorder(new EmptyBorder(0, 10, 8, 0)); s.setAlignmentX(0); root.add(s); }
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            Row r = new Row(icons == null ? null : icons[i], labels[i], null, () -> { res[0] = k; d.dispose(); });
            r.setAlignmentX(0);
            root.add(r);
        }
        JScrollPane sp = scroll(root);
        sp.getViewport().setBackground(BAR);
        d.setContentPane(sp);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.pack();
        d.setSize(Math.max(360, Math.min(d.getWidth() + 20, 640)), Math.min(d.getHeight(), 640));
        d.setLocationRelativeTo(owner(parent));
        d.setVisible(true);
        return res[0];
    }

    /** A clickable row: icon, title, optional subtitle. */
    static final class Row extends JPanel {
        boolean hover;
        Row(String icon, String title, String sub, Runnable click) {
            super(new BorderLayout(14, 0));
            setOpaque(false);
            setBorder(new EmptyBorder(9, 12, 9, 14));
            if (icon != null) { JLabel ic = new JLabel(icon(icon, 22, TEXT)); add(ic, BorderLayout.WEST); }
            JPanel c = col();
            JLabel a = label(title.contains("\n") ? "<html>" + esc(title) + "</html>" : title, 14.5f, TEXT);
            c.add(a);
            if (sub != null) c.add(label(sub.contains("\n") ? "<html>" + esc(sub) + "</html>" : sub, 12.5f, SUB));
            add(c, BorderLayout.CENTER);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                public void mouseClicked(MouseEvent e) { if (click != null) click.run(); }
            });
        }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        protected void paintComponent(Graphics g0) {
            if (!hover) return;
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            g.setColor(BTN); g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12); g.dispose();
        }
    }

    /** Wraps long messages to a readable width. */
    static Object wrap(String msg) {
        JTextArea t = new JTextArea(msg);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setEditable(false);
        t.setFocusable(false);
        t.setHighlighter(null);
        t.setOpaque(false);
        t.setForeground(TEXT);
        t.setFont(font(13.5f, Font.PLAIN));
        t.setBorder(new EmptyBorder(4, 2, 4, 2));
        int w = Math.min(460, Math.max(260, t.getFontMetrics(t.getFont()).stringWidth(msg) + 10));
        t.setSize(new Dimension(w, Short.MAX_VALUE));
        t.setPreferredSize(new Dimension(w, t.getPreferredSize().height));
        return t;
    }

    /** A short message that fades away, at the bottom of a window. */
    static void toast(Component anyChild, String msg) {
        Window w = anyChild instanceof Window ? (Window) anyChild : SwingUtilities.getWindowAncestor(anyChild);
        if (!(w instanceof RootPaneContainer)) return;
        final JLayeredPane lp = ((RootPaneContainer) w).getLayeredPane();
        final JLabel l = new JLabel("<html><div style='width:" + Math.min(520, 30 + msg.length() * 7) + "px'>" + esc(msg) + "</div></html>") {
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                g.setColor(new Color(0xEE3C3C40, true)); g.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                g.dispose(); super.paintComponent(g0);
            }
        };
        l.setForeground(TEXT);
        l.setFont(font(13.5f, Font.PLAIN));
        l.setBorder(new EmptyBorder(10, 16, 10, 16));
        Dimension d = l.getPreferredSize();
        l.setBounds((lp.getWidth() - d.width) / 2, lp.getHeight() - d.height - 40, d.width, d.height);
        lp.add(l, JLayeredPane.POPUP_LAYER);
        lp.repaint();
        Timer t = new Timer(Math.max(2600, msg.length() * 55), e -> { lp.remove(l); lp.repaint(); });
        t.setRepeats(false);
        t.start();
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>"); }

    /**
     * A progress window for a background task. A percentage in the message (for example "Importing… 45%") drives the
     * bar. It can be minimised to a small pill at the bottom of its window, and every running task is listed on the
     * library's Transfers page, where it can be shown again or cancelled.
     */
    static final class Busy extends JDialog {
        static final java.util.List<Busy> ACTIVE = new java.util.concurrent.CopyOnWriteArrayList<>();
        static final java.util.List<Runnable> WATCHERS = new java.util.concurrent.CopyOnWriteArrayList<>();
        static final Pattern P = Pattern.compile("(\\d{1,3})\\s*%");

        final JLabel msg = label("", 14, TEXT), pct = label(" ", 12.5f, SUB), big = label("", 22, TEXT), head = label("", 12, SUB);
        final Meter bar = new Meter();
        /** Optional counts for the stats line: done / total items, bytes so far (for the speed), item word. */
        volatile long sDone = -1, sTotal, sBytes;
        volatile String sUnit = "files";
        final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        final Window ownerWin;
        final long started = System.currentTimeMillis();
        volatile String text = "";
        volatile int percent = -1;
        volatile boolean cancelled, minimized, closed;
        Runnable onCancel;
        Pill pill;

        Busy(Component parent, String message) {
            super(parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent), ModalityType.MODELESS);
            ownerWin = getOwner();
            setUndecorated(true);
            // Opaque on purpose: see-through windows aren't drawn on every system (they showed as a white box).
            JPanel c = new JPanel(new BorderLayout(0, 0));
            c.setBackground(CARD);
            c.setBorder(BorderFactory.createLineBorder(LINE));
            // header: what's running, with Minimise and Transfers at the top right like a window's own buttons
            JPanel top = new JPanel(new BorderLayout(8, 0));
            top.setBackground(BAR);
            top.setBorder(new EmptyBorder(6, 16, 6, 6));
            head.setText("Insula  ·  working");
            top.add(head, BorderLayout.WEST);
            JPanel wb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            wb.setOpaque(false);
            Btn tr = new Btn(null, "download", Btn.GHOST, e -> { minimize(); if (DeskLibrary.instance != null) DeskLibrary.instance.showTransfers(); }) { public Dimension getPreferredSize() { return new Dimension(30, 26); } };
            tr.tip("Keep this running and open Transfers");
            Btn min = new Btn("—", null, Btn.GHOST, e -> minimize()) { public Dimension getPreferredSize() { return new Dimension(34, 26); } };
            min.tip("Minimise: keep this running in the background (it shows at the bottom of the window)");
            wb.add(tr);
            wb.add(min);
            top.add(wb, BorderLayout.EAST);
            MouseAdapter drag = new MouseAdapter() {
                Point at;
                public void mousePressed(MouseEvent e) { at = e.getPoint(); }
                public void mouseDragged(MouseEvent e) { if (at != null) { Point l = getLocation(); setLocation(l.x + e.getX() - at.x, l.y + e.getY() - at.y); } }
            };
            top.addMouseListener(drag);
            top.addMouseMotionListener(drag);
            c.add(top, BorderLayout.NORTH);
            JPanel body = new JPanel(new BorderLayout(0, 10));
            body.setOpaque(false);
            body.setBorder(new EmptyBorder(16, 22, 14, 18));
            JPanel line = new JPanel(new BorderLayout(16, 0));
            line.setOpaque(false);
            msg.setOpaque(false);
            line.add(msg, BorderLayout.CENTER);
            big.setFont(font(22, Font.BOLD));
            line.add(big, BorderLayout.EAST);
            body.add(line, BorderLayout.NORTH);
            bar.setPreferredSize(new Dimension(460, 8));
            body.add(bar, BorderLayout.CENTER);
            JPanel south = new JPanel(new BorderLayout(12, 0));
            south.setOpaque(false);
            south.add(pct, BorderLayout.WEST);
            buttons.setOpaque(false);
            south.add(buttons, BorderLayout.EAST);
            body.add(south, BorderLayout.SOUTH);
            c.add(body, BorderLayout.CENTER);
            setContentPane(c);
            setMessage(message);
            pack();
            setLocationRelativeTo(ownerWin);
            ACTIVE.add(this);
            fire();
        }

        static void fire() { SwingUtilities.invokeLater(() -> { for (Runnable r : WATCHERS) r.run(); }); }

        /** Counts for the stats line (speed, items left, time left); bytes may be 0 when unknown. */
        void stats(long done, long total, long bytes, String unit) {
            sDone = done; sTotal = total; sBytes = bytes; sUnit = unit;
            if (total > 0) setMessage(text.isEmpty() ? "Working" : text, (int) Math.min(100, done * 100 / total));
        }

        void setMessage(String m, int pctValue) { setMessage(m + " " + pctValue + "%"); }

        String statsLine() {
            long ms = Math.max(1, System.currentTimeMillis() - started);
            StringBuilder b = new StringBuilder();
            if (sDone >= 0 && sTotal > 0) {
                b.append(sDone).append(" of ").append(sTotal).append(' ').append(sUnit);
                long left = sTotal - sDone;
                if (sBytes > 0) b.append("  ·  ").append(Library.fmtSize((long) (sBytes * 1000.0 / ms))).append("/s");
                else b.append("  ·  ").append(Math.round(sDone * 1000.0 / ms)).append(' ').append(sUnit).append("/s");
                if (sDone > 0 && left > 0) {
                    long eta = (long) (left * (ms / (double) sDone) / 1000);
                    b.append("  ·  ").append(left).append(" left, about ").append(eta < 60 ? eta + " s" : (eta / 60) + " min " + (eta % 60) + " s");
                }
                b.append("  ·  ");
            }
            b.append(elapsed()).append(" so far");
            return b.toString();
        }

        String elapsed() {
            long s = (System.currentTimeMillis() - started) / 1000;
            return s < 60 ? s + " s" : (s / 60) + " min " + (s % 60) + " s";
        }

        void setMessage(String m) {
            String s0 = m == null ? "" : m;
            Matcher mt = P.matcher(s0);
            int v = -1;
            if (mt.find()) { v = Math.min(100, Integer.parseInt(mt.group(1))); s0 = s0.substring(0, mt.start()).trim(); }
            text = s0;
            percent = v;
            Runnable r = () -> {
                msg.setText(text);
                if (percent >= 0) { bar.setIndeterminate(false); bar.setValue(percent); big.setText(percent + "%"); }
                else big.setText("");
                pct.setText(statsLine());
                if (head.getText().startsWith("Insula")) head.setText(text.replaceAll("[:…].*$", "").trim());
                if (pill != null) pill.repaint();
                if (isVisible()) { Dimension d = getPreferredSize(); if (d.width > getWidth()) { pack(); } }
                for (Runnable w : WATCHERS) w.run();
            };
            if (SwingUtilities.isEventDispatchThread()) r.run(); else SwingUtilities.invokeLater(r);
        }

        /** Hides the window; the task keeps running and shows as a pill at the bottom of its window. */
        void minimize() {
            if (closed) return;
            minimized = true;
            setVisible(false);
            if (pill == null && ownerWin instanceof RootPaneContainer) pill = Pill.show(this);
            fire();
        }

        void restore() {
            if (closed) return;
            minimized = false;
            if (pill != null) { pill.remove(); pill = null; }
            setLocationRelativeTo(ownerWin);
            setVisible(true);
            toFront();
            fire();
        }

        void close() {
            SwingUtilities.invokeLater(() -> {
                closed = true;
                ACTIVE.remove(this);
                if (pill != null) { pill.remove(); pill = null; }
                dispose();
                for (Runnable w : WATCHERS) w.run();
            });
        }

        void cancel() { cancelled = true; if (onCancel != null) onCancel.run(); setMessage("Stopping…"); }

        volatile boolean paused;
        java.util.function.Consumer<Boolean> onPause;
        Btn pauseBtn;

        /** Adds Pause / Resume; p receives the new state (the task checks it between files or batches). */
        Busy pausable(java.util.function.Consumer<Boolean> p) {
            onPause = p;
            pauseBtn = btn("Pause", null, e -> setPaused(!paused));
            buttons.add(pauseBtn, 0);
            pack();
            setLocationRelativeTo(ownerWin);
            return this;
        }

        void setPaused(boolean on) {
            paused = on;
            if (onPause != null) onPause.accept(on);
            if (pauseBtn != null) { pauseBtn.text = on ? "Resume" : "Pause"; pauseBtn.revalidate(); pauseBtn.repaint(); }
            fire();
        }

        /** Adds a Cancel button that runs r (on the UI thread). */
        Busy cancellable(Runnable r) {
            onCancel = r;
            buttons.add(btn("Cancel", null, e -> cancel()));
            pack();
            setLocationRelativeTo(ownerWin);
            return this;
        }

        /** A slim rounded progress bar in the accent colour; indeterminate shows a sliding segment. */
        static final class Meter extends JComponent {
            boolean ind = true;
            int value;
            float phase;
            final javax.swing.Timer t = new javax.swing.Timer(30, e -> { phase = (phase + 0.012f) % 1.4f; repaint(); });
            Meter() { t.start(); }
            void setIndeterminate(boolean b) { ind = b; if (b) t.start(); else t.stop(); repaint(); }
            void setValue(int v) { value = v; repaint(); }
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                aa(g);
                int w = getWidth(), h = getHeight();
                g.setColor(new Color(0x45454A));
                g.fillRoundRect(0, 0, w, h, h, h);
                g.setColor(ACCENT);
                if (ind) { int x = (int) ((phase - 0.4f) * w), sw = (int) (w * 0.35f); g.setClip(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, h, h)); g.fillRoundRect(x, 0, sw, h, h, h); }
                else g.fillRoundRect(0, 0, Math.max(h, w * Math.max(0, Math.min(100, value)) / 100), h, h, h);
                g.dispose();
            }
            public void removeNotify() { super.removeNotify(); t.stop(); }
        }

        /** A minimised task: a small rounded pill with its progress, bottom left of its window. Click to show it again. */
        static final class Pill extends JComponent {
            final Busy b;
            final JLayeredPane lp;
            Pill(Busy b, JLayeredPane lp) {
                this.b = b; this.lp = lp;
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setToolTipText("Running in the background. Click to show.");
                addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { b.restore(); } });
            }
            static Pill show(Busy b) {
                JLayeredPane lp = ((RootPaneContainer) b.ownerWin).getLayeredPane();
                Pill p = new Pill(b, lp);
                lp.add(p, JLayeredPane.PALETTE_LAYER);
                p.place();
                lp.addComponentListener(new ComponentAdapter() { public void componentResized(ComponentEvent e) { p.place(); } });
                return p;
            }
            void place() {
                int i = 0;
                for (Component c : lp.getComponentsInLayer(JLayeredPane.PALETTE_LAYER)) if (c instanceof Pill && c != this && c.getY() > 0) i++;
                setBounds(16, lp.getHeight() - 58 - i * 50, 360, 42);
                repaint();
            }
            void remove() { lp.remove(this); lp.repaint(); }
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                aa(g);
                int w = getWidth(), h = getHeight();
                g.setColor(new Color(0x26, 0x26, 0x29));
                g.fill(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, h, h));
                g.setColor(ACCENT);
                g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, w - 2, h - 2, h, h));
                int p = b.percent;
                // progress ring
                g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(LINE);
                g.drawOval(12, 10, 22, 22);
                g.setColor(ACCENT);
                if (p >= 0) g.drawArc(12, 10, 22, 22, 90, -Math.round(p * 3.6f));
                else { int a = (int) ((System.currentTimeMillis() / 4) % 360); g.drawArc(12, 10, 22, 22, a, 100); repaint(60); }
                g.setFont(font(12.5f, Font.PLAIN));
                FontMetrics fm = g.getFontMetrics();
                String t = (p >= 0 ? p + "%  " : "") + b.text;
                g.setColor(TEXT);
                g.drawString(DeskLibrary.clip(t, fm, w - 60), 44, (h - fm.getHeight()) / 2 + fm.getAscent());
                g.dispose();
            }
        }
    }

    static String friendly(Throwable t) { return Ui0.friendly(t); }

    /** Plain-language error messages, the same wording as the Android app's. */
    static final class Ui0 {
        static String friendly(Throwable t) {
            if (t == null) return "Something went wrong.";
            if (t instanceof OutOfMemoryError) return "Not enough memory for that. Close other programs and try again, or choose a lower quality.";
            if (t instanceof java.io.FileNotFoundException) return "The file is no longer available. It may have been moved or deleted.";
            if (t instanceof java.net.UnknownHostException) return "Can't reach the server. Check the internet connection or VPN.";
            if (t instanceof java.net.SocketTimeoutException) return "The server took too long to answer. Try again, or check the connection.";
            if (t instanceof javax.net.ssl.SSLException) return "A secure connection couldn't be made. Check the server address and its certificate.";
            if (t instanceof java.util.zip.ZipException) return "This ZIP file is damaged or incomplete.";
            if (t instanceof ArrayIndexOutOfBoundsException || t instanceof NegativeArraySizeException)
                return "This image couldn't be read. The file may be damaged, truncated, or use an unusual encoding.";
            String m = t.getMessage();
            return m == null || m.trim().isEmpty() ? "Something went wrong (" + t.getClass().getSimpleName() + "). Try again; if it keeps happening, report it from About." : m;
        }
    }
}
