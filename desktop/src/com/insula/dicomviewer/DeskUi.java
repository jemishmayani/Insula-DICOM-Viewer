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

/**
 * Desktop theme and components: one design system ("Insula dark") for every window, drawn identically on every system.
 *
 * Tokens. Surfaces go from the window base (BG) up through bars and panels (BAR), cards and fields (CARD), and
 * neutral buttons (BTN, BTN_HOVER). Lines: LINE for outlines, LINE_SOFT for dividers. One accent blue (BTN_ON /
 * ACCENT) fills primary buttons and "on" states; VALUE is the same blue made readable as text; SELECT tints a
 * selected row. Text: TEXT, SUB (secondary), MUTED (disabled). Corners: R_SM for small marks, R_MD for every
 * control (buttons, fields, drop-downs, menu rows), R_LG for cards and panels. Every control is CONTROL_H high.
 * Standard Swing parts (menus, tabs, tables, spinners, check boxes, file choosers) get the same look through
 * install(), so nothing shows the stock Java style.
 */
final class DeskUi {
    static final Color CANVAS = Color.BLACK, BG = new Color(0x141518), BAR = new Color(0x1C1D21), CARD = new Color(0x25272C),
            LINE = new Color(0x373A41), LINE_SOFT = new Color(0x2A2C31), BTN = new Color(0x2E3036), BTN_HOVER = new Color(0x393C43),
            BTN_ON = new Color(0x2B7DE9), ACCENT = BTN_ON, ACCENT_HOVER = new Color(0x4790F0), ACCENT_DOWN = new Color(0x2169CC),
            VALUE = new Color(0x6DB0FF), SELECT = new Color(0x1E3557), SELECT_LINE = new Color(0x2F5A8C),
            TEXT = new Color(0xECEDF0), SUB = new Color(0xA0A4AD), MUTED = new Color(0x676B74),
            WARN = new Color(0xF2B44E), GOOD = new Color(0x62C98E), BAD = new Color(0xEE6B6B),
            HEAD = new Color(0x0F1013), TIP = new Color(0x30333A);
    static final Color[] PLANE = {new Color(0xEF5350), new Color(0x66BB6A), new Color(0xFFCA28), new Color(0x42A5F5)};
    static final int R_SM = 6, R_MD = 10, R_LG = 14, CONTROL_H = 34;
    static String family = Font.SANS_SERIF;

    /** Registers Inter (SIL Open Font License 1.1, bundled in the app with its licence) so every platform shows the same type. */
    static boolean loadBundledFont() {
        int ok = 0;
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        for (String n : new String[]{"Inter-Regular.ttf", "Inter-Bold.ttf"}) {
            try (java.io.InputStream in = DeskUi.class.getResourceAsStream("/fonts/" + n)) {
                if (in != null && ge.registerFont(Font.createFont(Font.TRUETYPE_FONT, in))) ok++;
            } catch (Exception ignored) { }
        }
        // registerFont returns false when the same font is already installed on the computer, which is fine too
        return ok > 0 || java.util.Arrays.asList(ge.getAvailableFontFamilyNames()).contains("Inter") && DeskUi.class.getResource("/fonts/Inter-Regular.ttf") != null;
    }

    /** A token with an alpha (0..255), for overlays drawn over images. */
    static Color alpha(Color c, int a) { return new Color(c.getRed(), c.getGreen(), c.getBlue(), a); }

    /** Sets up fonts and the theme for standard Swing parts (menus, tabs, dialogs, text fields, tables...). */
    static void install() {
        System.setProperty("awt.useSystemAAFontSettings", "lcd");
        System.setProperty("swing.aatext", "true");
        if (DeskPlatform.isMac()) System.setProperty("apple.laf.useScreenMenuBar", "true");
        String[] want = DeskPlatform.isWindows() ? new String[]{"Segoe UI Variable Text", "Segoe UI", "Tahoma"} : DeskPlatform.isMac()
                ? new String[]{"SF Pro Text", "Helvetica Neue", "Helvetica"} : new String[]{"Inter", "Cantarell", "Noto Sans", "Ubuntu", "DejaVu Sans"};
        if (loadBundledFont()) family = "Inter";
        else {
            java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
            for (String w : want) if (have.contains(w)) { family = w; break; }
        }
        try { UIManager.setLookAndFeel("javax.swing.plaf.metal.MetalLookAndFeel"); } catch (Exception ignored) { }
        Font f = font(13.5f, Font.PLAIN), small = font(12.5f, Font.PLAIN);
        javax.swing.border.Border pad = new EmptyBorder(0, 0, 0, 0), popup = new PopupBorder();
        Object[] kv = {
                "Panel.background", BG, "Label.foreground", TEXT, "Label.font", f, "Label.disabledForeground", MUTED,
                "OptionPane.background", BAR, "OptionPane.messageForeground", TEXT, "OptionPane.messageFont", f, "OptionPane.buttonFont", f,
                "Button.background", BTN, "Button.foreground", TEXT, "Button.font", f, "Button.select", BTN_HOVER, "Button.focus", ACCENT,
                "Button.border", new EmptyBorder(7, 16, 7, 16), "Button.disabledText", MUTED,
                "ToggleButton.background", BTN, "ToggleButton.foreground", TEXT, "ToggleButton.font", f, "ToggleButton.border", new EmptyBorder(5, 8, 5, 8),
                "TextField.background", CARD, "TextField.foreground", TEXT, "TextField.caretForeground", TEXT, "TextField.font", f,
                "TextField.selectionBackground", BTN_ON, "TextField.selectionForeground", Color.WHITE, "TextField.inactiveForeground", SUB,
                "TextField.inactiveBackground", BAR, "TextField.disabledBackground", BAR, "TextField.border", new FieldBorder(),
                "FormattedTextField.background", CARD, "FormattedTextField.foreground", TEXT, "FormattedTextField.caretForeground", TEXT,
                "FormattedTextField.font", f, "FormattedTextField.selectionBackground", BTN_ON, "FormattedTextField.selectionForeground", Color.WHITE,
                "FormattedTextField.border", new FieldBorder(), "FormattedTextField.inactiveBackground", BAR,
                "PasswordField.background", CARD, "PasswordField.foreground", TEXT, "PasswordField.caretForeground", TEXT, "PasswordField.font", f,
                "PasswordField.selectionBackground", BTN_ON, "PasswordField.selectionForeground", Color.WHITE,
                "PasswordField.border", new FieldBorder(), "PasswordField.inactiveBackground", BAR,
                "TextArea.background", CARD, "TextArea.foreground", TEXT, "TextArea.font", f, "TextArea.caretForeground", TEXT,
                "TextArea.selectionBackground", BTN_ON, "TextArea.selectionForeground", Color.WHITE, "TextArea.inactiveForeground", SUB,
                "EditorPane.background", CARD, "EditorPane.foreground", TEXT, "EditorPane.font", f, "EditorPane.selectionBackground", BTN_ON,
                "TextPane.background", CARD, "TextPane.foreground", TEXT, "TextPane.font", f, "TextPane.selectionBackground", BTN_ON,
                "ComboBox.background", CARD, "ComboBox.foreground", TEXT, "ComboBox.font", f, "ComboBox.selectionBackground", BTN_HOVER,
                "ComboBox.selectionForeground", TEXT, "ComboBox.buttonBackground", CARD, "ComboBox.disabledForeground", MUTED,
                "CheckBox.background", BAR, "CheckBox.foreground", TEXT, "CheckBox.font", f, "CheckBox.disabledText", MUTED,
                "RadioButton.background", BAR, "RadioButton.foreground", TEXT, "RadioButton.font", f, "RadioButton.disabledText", MUTED,
                "PopupMenu.background", CARD, "PopupMenu.border", popup,
                "MenuBar.background", BAR, "MenuBar.foreground", TEXT, "MenuBar.font", f,
                "MenuBar.border", BorderFactory.createMatteBorder(0, 0, 1, 0, LINE_SOFT),
                "MenuBar.selectionBackground", BTN_HOVER, "MenuBar.selectionForeground", TEXT, "MenuBar.highlight", BAR, "MenuBar.shadow", BAR,
                "Menu.background", CARD, "Menu.foreground", TEXT, "Menu.font", f, "Menu.selectionBackground", BTN_HOVER, "Menu.selectionForeground", TEXT,
                "Menu.acceleratorForeground", SUB, "Menu.acceleratorSelectionForeground", TEXT, "Menu.disabledForeground", MUTED,
                "Menu.border", new EmptyBorder(7, 12, 7, 12), "Menu.arrowIcon", new ArrowIcon(), "Menu.borderPainted", Boolean.FALSE,
                "MenuItem.background", CARD, "MenuItem.foreground", TEXT, "MenuItem.font", f, "MenuItem.selectionBackground", BTN_HOVER,
                "MenuItem.selectionForeground", TEXT, "MenuItem.acceleratorForeground", SUB, "MenuItem.acceleratorSelectionForeground", TEXT,
                "MenuItem.acceleratorFont", small, "MenuItem.disabledForeground", MUTED, "MenuItem.border", new EmptyBorder(7, 12, 7, 14),
                "MenuItem.checkIcon", new BlankIcon(0), "MenuItem.borderPainted", Boolean.FALSE,
                "CheckBoxMenuItem.background", CARD, "CheckBoxMenuItem.foreground", TEXT, "CheckBoxMenuItem.font", f,
                "CheckBoxMenuItem.selectionBackground", BTN_HOVER, "CheckBoxMenuItem.selectionForeground", TEXT,
                "CheckBoxMenuItem.acceleratorForeground", SUB, "CheckBoxMenuItem.acceleratorFont", small, "CheckBoxMenuItem.disabledForeground", MUTED,
                "CheckBoxMenuItem.border", new EmptyBorder(7, 12, 7, 14), "CheckBoxMenuItem.checkIcon", new BlankIcon(0),
                "RadioButtonMenuItem.background", CARD, "RadioButtonMenuItem.foreground", TEXT, "RadioButtonMenuItem.font", f,
                "RadioButtonMenuItem.selectionBackground", BTN_HOVER, "RadioButtonMenuItem.selectionForeground", TEXT,
                "RadioButtonMenuItem.acceleratorForeground", SUB, "RadioButtonMenuItem.acceleratorFont", small,
                "RadioButtonMenuItem.disabledForeground", MUTED, "RadioButtonMenuItem.border", new EmptyBorder(7, 12, 7, 14),
                "RadioButtonMenuItem.checkIcon", new BlankIcon(0),
                "Separator.foreground", LINE_SOFT, "Separator.background", CARD, "PopupMenuSeparator.foreground", LINE, "PopupMenuSeparator.background", CARD,
                "ToolTip.background", TIP, "ToolTip.foreground", TEXT, "ToolTip.font", small,
                "ToolTip.border", BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), new EmptyBorder(5, 9, 5, 9)),
                "ScrollPane.background", BG, "Viewport.background", BG, "ScrollPane.border", pad, "ScrollBar.width", 10,
                "ScrollBar.background", BG, "ScrollBar.thumb", BTN_HOVER, "ScrollBar.track", BG,
                "ProgressBar.foreground", ACCENT, "ProgressBar.background", LINE, "ProgressBar.border", pad,
                "ProgressBar.selectionForeground", TEXT, "ProgressBar.selectionBackground", TEXT,
                "Slider.background", BAR, "Slider.foreground", ACCENT, "Slider.focus", new Color(0, 0, 0, 0),
                "Spinner.background", CARD, "Spinner.foreground", TEXT, "Spinner.font", f, "Spinner.border", new FieldBorder(),
                "List.background", CARD, "List.foreground", TEXT, "List.font", f, "List.selectionBackground", SELECT, "List.selectionForeground", TEXT,
                "List.focusCellHighlightBorder", new EmptyBorder(5, 10, 5, 10), "List.cellNoFocusBorder", new EmptyBorder(5, 10, 5, 10),
                "List.focusSelectedCellHighlightBorder", new EmptyBorder(5, 10, 5, 10),
                "Table.background", CARD, "Table.foreground", TEXT, "Table.font", f, "Table.gridColor", LINE_SOFT, "Table.selectionBackground", SELECT,
                "Table.selectionForeground", TEXT, "Table.rowHeight", 28, "Table.focusCellHighlightBorder", new EmptyBorder(0, 8, 0, 8),
                "Table.cellNoFocusBorder", new EmptyBorder(0, 8, 0, 8), "Table.focusCellBackground", SELECT, "Table.focusCellForeground", TEXT,
                "Table.scrollPaneBorder", BorderFactory.createLineBorder(LINE_SOFT),
                "TableHeader.background", BAR, "TableHeader.foreground", SUB, "TableHeader.font", font(12f, Font.BOLD),
                "TableHeader.cellBorder", BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE), new EmptyBorder(6, 8, 6, 8)),
                "TabbedPane.background", BAR, "TabbedPane.foreground", SUB, "TabbedPane.font", f, "TabbedPane.selected", BAR,
                "TabbedPane.contentAreaColor", BAR, "TabbedPane.tabAreaBackground", BAR, "TabbedPane.light", LINE_SOFT,
                "TabbedPane.highlight", LINE_SOFT, "TabbedPane.shadow", LINE_SOFT, "TabbedPane.darkShadow", LINE_SOFT, "TabbedPane.focus", ACCENT,
                "FileChooser.listViewBackground", CARD, "TitledBorder.titleColor", SUB, "Viewport.foreground", TEXT,
                "FileChooser.upFolderIcon", icon("back", 18, TEXT), "FileChooser.homeFolderIcon", icon("folder", 18, TEXT),
                "FileChooser.newFolderIcon", icon("plus", 18, TEXT), "FileChooser.listViewIcon", icon("menu", 18, TEXT),
                "FileChooser.detailsViewIcon", icon("grid", 18, TEXT), "FileView.directoryIcon", icon("folder", 18, VALUE),
                "FileView.fileIcon", icon("file", 18, SUB), "FileView.computerIcon", icon("server", 18, SUB),
                "FileView.hardDriveIcon", icon("server", 18, SUB), "FileView.floppyDriveIcon", icon("save", 18, SUB),
                "Tree.background", CARD, "Tree.foreground", TEXT, "Tree.textForeground", TEXT, "Tree.textBackground", CARD,
                "Tree.selectionBackground", SELECT, "Tree.selectionForeground", TEXT, "Tree.font", f,
                "SplitPane.background", BG, "SplitPane.dividerSize", 6, "SplitPane.border", pad, "SplitPaneDivider.border", pad,
                "Desktop.background", BG, "RootPane.background", BG,
                // The app's own painters for standard parts (all classes below):
                "ComboBoxUI", DarkCombo.class.getName(), "TextFieldUI", FieldUi.class.getName(),
                "PasswordFieldUI", PasswordUi.class.getName(), "FormattedTextFieldUI", FormattedUi.class.getName(),
                "ButtonUI", ButtonUi.class.getName(), "ToggleButtonUI", ToggleUi.class.getName(),
                "CheckBoxUI", CheckUi.class.getName(), "RadioButtonUI", RadioUi.class.getName(),
                "ScrollBarUI", ThinBar.class.getName(), "SliderUI", FlatSlider.class.getName(),
                "ProgressBarUI", FlatProgress.class.getName(), "SpinnerUI", FlatSpinner.class.getName(),
                "TabbedPaneUI", Tabs.class.getName(), "PopupMenuSeparatorUI", MenuSep.class.getName(),
                "SeparatorUI", MenuSep.class.getName(), "MenuItemUI", MenuItemUi.class.getName(),
                "CheckBoxMenuItemUI", CheckMenuUi.class.getName(), "RadioButtonMenuItemUI", RadioMenuUi.class.getName(),
                "MenuUI", MenuUi.class.getName(), "MenuBarUI", MenuBarUi.class.getName(),
        };
        for (int i = 0; i < kv.length; i += 2) UIManager.put(kv[i], kv[i + 1]);
        ToolTipManager.sharedInstance().setInitialDelay(450);
        UIManager.put("CheckBox.icon", new CheckIcon(false));
        UIManager.put("RadioButton.icon", new RadioIcon());
        UIManager.put("CheckBox.focus", new Color(0, 0, 0, 0));
        UIManager.put("RadioButton.focus", new Color(0, 0, 0, 0));
        UIManager.put("ComboBox.border", BorderFactory.createEmptyBorder());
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
            return new Dimension(w + (text == null || text.isEmpty() ? 14 : 30), CONTROL_H);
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
            if (kind == PRIMARY) bg = !isEnabled() ? BTN : down ? ACCENT_DOWN : hover ? ACCENT_HOVER : BTN_ON;
            else if (on) bg = down ? ACCENT_DOWN : BTN_ON;
            else if (kind == NORMAL) bg = !isEnabled() ? BTN : down ? CARD : hover ? BTN_HOVER : BTN;
            else if (hover || down) bg = down ? CARD : BTN_HOVER;
            if (bg != null) { g.setColor(bg); g.fill(new RoundRectangle2D.Float(0, 0, w, h, R_MD, R_MD)); }
            Color fg = isEnabled() ? (kind == PRIMARY || on ? Color.WHITE : isForegroundSet() ? getForeground() : TEXT) : MUTED;
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            if (kind == TOOL) {
                if (iconName != null) new DeskIcons(iconName, 22, isEnabled() ? (on || hover ? TEXT : iconColor) : MUTED).paintIcon(this, g, (w - 22) / 2, compact ? (h - 22) / 2 : 7);
                if (text != null && !compact) { g.setColor(fg); g.drawString(text, (w - fm.stringWidth(text)) / 2, h - 9); }
            } else {
                int tw = text == null || text.isEmpty() ? 0 : fm.stringWidth(text);
                int cw = (iconName != null ? 20 : 0) + (iconName != null && tw > 0 ? 8 : 0) + tw, x = (w - cw) / 2;
                if (iconName != null) { new DeskIcons(iconName, 20, isEnabled() ? (on || kind == PRIMARY ? Color.WHITE : iconColor) : MUTED).paintIcon(this, g, x, (h - 20) / 2); x += 28; }
                if (tw > 0) { g.setColor(fg); g.drawString(text, x, (h - fm.getHeight()) / 2 + fm.getAscent()); }
            }
            g.dispose();
        }
    }

    // ---------------- toolbar buttons: one look everywhere ----------------
    static final Color TOOL_FILL = CARD, TOOL_EDGE = LINE, TOOL_EDGE_HOVER = new Color(0x4C5059);

    /** The outlined, lightly filled box of a toolbar button (x0..x0+w), so every tool reads as a button before it's touched. */
    static java.awt.geom.RoundRectangle2D toolShape(int x0, int w, int h) { return new RoundRectangle2D.Float(x0 + 2.5f, 3.5f, w - 5, h - 7, R_MD, R_MD); }

    static void toolBox(Graphics2D g, int x0, int w, int h, boolean on, boolean hover, boolean down, boolean enabled) {
        java.awt.geom.RoundRectangle2D box = toolShape(x0, w, h);
        g.setColor(on ? (down ? ACCENT_DOWN : BTN_ON) : down ? BTN : hover && enabled ? BTN_HOVER : TOOL_FILL);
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
        if (icon != null) new DeskIcons(icon, 22, enabled ? (lit ? TEXT : iconColor) : MUTED).paintIcon(c, g, x0 + (w - 22) / 2, top);
        if (label) {
            g.setColor(enabled ? (lit ? TEXT : SUB) : MUTED);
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
            boolean en = c == null || c.isEnabled();
            if (!menu) {
                g.setColor(on ? (en ? BTN_ON : BTN_HOVER) : CARD);
                g.fillRoundRect(x + 1, y + 1, 16, 16, R_SM, R_SM);
                g.setColor(on ? (en ? BTN_ON : BTN_HOVER) : en ? TOOL_EDGE_HOVER : LINE);
                g.drawRoundRect(x + 1, y + 1, 15, 15, R_SM, R_SM);
            }
            if (on) {
                g.setColor(menu ? (en ? VALUE : MUTED) : Color.WHITE);
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawPolyline(new int[]{x + 5, x + 8, x + 13}, new int[]{y + 9, y + 12, y + 6}, 3);
            }
            g.dispose();
        }
    }

    /**
     * Drop-downs: the same rounded field as text fields (outline lights up under the mouse and in the accent while
     * open), a chevron, and a menu-style list. The value is shown through the list's renderer, so drop-downs with
     * their own renderer (the file chooser's file types, say) show the same words in the field as in the list.
     */
    public static final class DarkCombo extends javax.swing.plaf.basic.BasicComboBoxUI {
        boolean hover;
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new DarkCombo(); }
        @Override public void installUI(JComponent c) {
            super.installUI(c);
            c.setOpaque(false);
            c.setBorder(new EmptyBorder(3, 12, 3, 6));
            c.setFont(font(13.5f, Font.PLAIN));
            c.setForeground(TEXT);
            c.setBackground(CARD);
            MouseAdapter m = new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; c.repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; c.repaint(); }
            };
            c.addMouseListener(m);
            for (Component k : c.getComponents()) k.addMouseListener(m);
        }
        @Override protected JButton createArrowButton() {
            JButton b = new JButton(icon("chevron", 16, SUB));
            b.setBorder(new EmptyBorder(0, 4, 0, 4));
            b.setContentAreaFilled(false);
            b.setFocusable(false);
            b.setOpaque(false);
            return b;
        }
        @Override protected javax.swing.plaf.basic.ComboPopup createPopup() {
            javax.swing.plaf.basic.BasicComboPopup p = new javax.swing.plaf.basic.BasicComboPopup(comboBox) {
                @Override protected void configureList() {
                    super.configureList();
                    list.setBackground(CARD);
                    list.setSelectionBackground(BTN_HOVER);
                    list.setSelectionForeground(TEXT);
                }
                @Override protected JScrollPane createScroller() {
                    JScrollPane sp = super.createScroller();
                    sp.setBorder(BorderFactory.createEmptyBorder());
                    sp.getVerticalScrollBar().setUI(new ThinBar());
                    return sp;
                }
            };
            p.setBorder(new PopupBorder());
            return p;
        }
        @Override public void paint(Graphics g0, JComponent c) {
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            boolean open = comboBox.isPopupVisible();
            g.setColor(comboBox.isEnabled() ? CARD : BAR);
            g.fill(new RoundRectangle2D.Float(0, 0, c.getWidth(), c.getHeight(), R_MD, R_MD));
            g.setColor(open ? ACCENT : hover && comboBox.isEnabled() ? TOOL_EDGE_HOVER : LINE);
            g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, c.getWidth() - 1, c.getHeight() - 1, R_MD, R_MD));
            g.dispose();
            super.paint(g0, c);
        }
        @Override public void paintCurrentValueBackground(Graphics g, Rectangle b, boolean hasFocus) { }
        @Override public void paintCurrentValue(Graphics g, Rectangle bounds, boolean hasFocus) {
            Object v = comboBox.getSelectedItem();
            String t = v == null ? "" : v.toString();
            @SuppressWarnings("unchecked") ListCellRenderer<Object> r = (ListCellRenderer<Object>) comboBox.getRenderer();
            if (r != null) {
                Component k = r.getListCellRendererComponent(listBox, v, -1, false, false);
                if (k instanceof JLabel) t = ((JLabel) k).getText();
            }
            g.setFont(comboBox.getFont());
            g.setColor(comboBox.isEnabled() ? TEXT : MUTED);
            FontMetrics fm = g.getFontMetrics();
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.drawString(DeskLibrary.clip(t == null ? "" : t, fm, bounds.width), bounds.x, bounds.y + (bounds.height - fm.getHeight()) / 2 + fm.getAscent());
        }
        @Override protected ListCellRenderer<Object> createRenderer() {
            return new DefaultListCellRenderer() {
                public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean f) {
                    JLabel r = (JLabel) super.getListCellRendererComponent(l, v, i, sel, false);
                    r.setBorder(new EmptyBorder(7, 12, 7, 12));
                    r.setOpaque(true);
                    r.setBackground(sel ? BTN_HOVER : CARD);
                    r.setForeground(TEXT);
                    r.setFont(font(13.5f, Font.PLAIN));
                    boolean cur = i >= 0 && v != null && v.equals(comboBox.getSelectedItem());
                    r.setIcon(new MarkIcon(cur));
                    r.setIconTextGap(6);
                    return r;
                }
            };
        }
        @Override public Dimension getMinimumSize(JComponent c) { Dimension d = super.getMinimumSize(c); return new Dimension(d.width + 8, Math.max(CONTROL_H, d.height)); }
        @Override public Dimension getPreferredSize(JComponent c) { Dimension d = super.getPreferredSize(c); return new Dimension(d.width + 8, Math.max(CONTROL_H, d.height)); }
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
            protected void paintComponent(Graphics g0) {
                if (on || !isEnabled()) { super.paintComponent(g0); return; }
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                g.setColor(down ? CARD : hover ? BTN_HOVER : BTN);
                g.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), R_MD, R_MD));
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                g.setColor(TEXT);
                g.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g.dispose();
            }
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
        s.setUI(new FlatSlider(s));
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
            g.setColor(on ? BTN_ON : BTN_HOVER); g.fillRoundRect(0, y, 40, 22, 22, 22);
            g.setColor(on ? Color.WHITE : new Color(0xC9CCD2)); g.fillOval(on ? 20 : 2, y + 2, 18, 18);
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
        JLabel l = label(t.toUpperCase(java.util.Locale.getDefault()), 11.5f, SUB);
        l.setFont(caps(11.5f));
        l.setBorder(new EmptyBorder(18, 2, 6, 0));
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

    /** Thin, rounded scrollbars with no arrow buttons, in every scroll pane. */
    public static final class ThinBar extends BasicScrollBarUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new ThinBar(); }
        protected void configureScrollBarColors() { thumbColor = new Color(0x4A4D55); trackColor = BG; }
        protected JButton createDecreaseButton(int o) { return zero(); }
        protected JButton createIncreaseButton(int o) { return zero(); }
        static JButton zero() { JButton b = new JButton(); b.setPreferredSize(new Dimension(0, 0)); return b; }
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) { }
        protected void paintThumb(Graphics g0, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            Graphics2D g = (Graphics2D) g0.create();
            aa(g);
            g.setColor(isThumbRollover() || isDragging ? new Color(0x6A6E78) : thumbColor);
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
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(BAR);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setOpaque(false);
        content.setBorder(new EmptyBorder(20, 24, 18, 24));
        if (title != null && !title.isEmpty()) content.add(title(title, 17), BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        root.add(content, BorderLayout.CENTER);
        JPanel br = footer();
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
            g.setColor(BTN); g.fillRoundRect(0, 0, getWidth(), getHeight(), R_MD, R_MD); g.dispose();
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

    /**
     * Runs step with 0..1 (fast start, soft landing) over ms on the screen's own rhythm, then done. Goes straight to the
     * end when on isn't on screen or the system asks for less motion.
     */
    static void animate(Component on, int ms, java.util.function.DoubleConsumer step, Runnable done) {
        if (Motion.reduced || !on.isShowing()) { step.accept(1); if (done != null) done.run(); return; }
        final double start = DeskTicker.now();
        final DeskTicker[] t = new DeskTicker[1];
        t[0] = new DeskTicker(() -> {
            double k = (DeskTicker.now() - start) / ms;
            if (k >= 1 || !on.isShowing()) { t[0].stop(); step.accept(1); if (done != null) done.run(); }
            else step.accept(Motion.ease(k));
        });
        t[0].start();
    }

    /** Holds a side panel that slides in and out at the edge of a window; the rest of the window moves with it. */
    static final class Drawer extends JPanel {
        final JComponent pane;
        private double open = 1;
        private int run;

        Drawer(JComponent pane) { super(null); this.pane = pane; setOpaque(false); add(pane); }

        public Dimension getPreferredSize() { return new Dimension((int) Math.round(pane.getPreferredSize().width * open), pane.getPreferredSize().height); }
        public Dimension getMinimumSize() { return new Dimension(0, 0); }
        /** The panel keeps its full width and slides behind the window's edge, so nothing in it is squeezed. */
        public void doLayout() { int w = pane.getPreferredSize().width; pane.setBounds(getWidth() - w, 0, w, getHeight()); }

        void set(boolean on) {
            final double from = isVisible() ? open : 0, to = on ? 1 : 0;
            final int me = ++run;
            if (from == to) { open = to; setVisible(on); return; }
            open = from;
            if (on) setVisible(true);
            animate(this, Motion.MOVE_MS, k -> { if (me != run) return; open = from + (to - from) * k; revalidate(); }, () -> { if (me == run) { setVisible(on); revalidate(); } });
        }
    }

    /** A short message that fades away, at the bottom of a window. */
    static void toast(Component anyChild, String msg) {
        Window w = anyChild instanceof Window ? (Window) anyChild : SwingUtilities.getWindowAncestor(anyChild);
        if (!(w instanceof RootPaneContainer)) return;
        final JLayeredPane lp = ((RootPaneContainer) w).getLayeredPane();
        final class Toast extends JLabel {
            float show = Motion.reduced ? 1 : 0;
            Toast(String t) { super(t); }
            public void paint(Graphics g0) {
                if (show >= 1) { super.paint(g0); return; }
                Graphics2D g = (Graphics2D) g0.create();
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0, show)));
                super.paint(g);
                g.dispose();
            }
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                g.setColor(alpha(TIP, 0xF2)); g.fillRoundRect(0, 0, getWidth(), getHeight(), R_LG, R_LG);
                g.setColor(LINE); g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, R_LG, R_LG);
                g.dispose(); super.paintComponent(g0);
            }
        }
        final Toast l = new Toast("<html><div style='width:" + Math.min(520, 30 + msg.length() * 7) + "px'>" + esc(msg) + "</div></html>");
        l.setForeground(TEXT);
        l.setFont(font(13.5f, Font.PLAIN));
        l.setBorder(new EmptyBorder(10, 16, 10, 16));
        Dimension d = l.getPreferredSize();
        l.setBounds((lp.getWidth() - d.width) / 2, lp.getHeight() - d.height - 40, d.width, d.height);
        lp.add(l, JLayeredPane.POPUP_LAYER);
        l.repaint();
        animate(lp, 160, k -> { l.show = (float) k; l.repaint(); }, null);
        Timer t = new Timer(Math.max(2600, msg.length() * 55), e -> animate(lp, 220, k -> { l.show = (float) (1 - k); l.repaint(); }, () -> { lp.remove(l); lp.repaint(l.getBounds()); }));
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
        final long created = System.currentTimeMillis();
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
            final DeskTicker t = new DeskTicker(() -> { phase = (float) (DeskTicker.now() / 1000 * 0.4 % 1.4); repaint(); });
            Meter() { t.start(); }
            void setIndeterminate(boolean b) { ind = b; if (b) t.start(); else t.stop(); repaint(); }
            void setValue(int v) { value = v; repaint(); }
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                aa(g);
                int w = getWidth(), h = getHeight();
                g.setColor(LINE);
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
                g.setColor(CARD);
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

    /** The bottom bar of a dialog: a divider line, then its buttons on the right (main action last). */
    static JPanel footer() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        p.setBackground(BAR);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LINE_SOFT), new EmptyBorder(12, 16, 12, 16)));
        return p;
    }

    /** Small capitals for section headings, slightly spaced out. */
    static Font caps(float size) {
        java.util.Map<java.awt.font.TextAttribute, Object> a = new java.util.HashMap<>();
        a.put(java.awt.font.TextAttribute.TRACKING, 0.06f);
        return font(size, Font.BOLD).deriveFont(a);
    }

    /** Fills a selected or hovered navigation row (settings sections, library pages): one look everywhere. */
    static void navFill(Graphics2D g, int x, int y, int w, int h, boolean on, boolean hover) {
        if (!on && !hover) return;
        g.setColor(on ? SELECT : BTN);
        g.fill(new RoundRectangle2D.Float(x, y, w, h, R_MD, R_MD));
        if (on) { g.setColor(ACCENT); g.fill(new RoundRectangle2D.Float(x, y + h / 2f - 8, 3, 16, 3, 3)); }
    }

    // ---------------- the theme for standard Swing parts ----------------

    /** The outline of text fields, spinners and password boxes: rounded, lit in the accent while typing. */
    static class FieldBorder extends javax.swing.border.AbstractBorder implements javax.swing.plaf.UIResource {
        public Insets getBorderInsets(Component c) { return new Insets(7, 10, 7, 10); }
        public Insets getBorderInsets(Component c, Insets i) { i.set(7, 10, 7, 10); return i; }
        public void paintBorder(Component c, Graphics g0, int x, int y, int w, int h) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            boolean focus = c.isFocusOwner() || (c instanceof JSpinner && ((JSpinner) c).getEditor() instanceof JSpinner.DefaultEditor
                    && ((JSpinner.DefaultEditor) ((JSpinner) c).getEditor()).getTextField().isFocusOwner());
            boolean editable = !(c instanceof javax.swing.text.JTextComponent) || ((javax.swing.text.JTextComponent) c).isEditable();
            g.setColor(focus && editable ? ACCENT : LINE);
            g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, R_MD, R_MD));
            g.dispose();
        }
    }

    /** Fills the rounded field behind text fields that use FieldBorder (others, inside tables say, paint as usual). */
    static void fieldBackground(Graphics g0, JComponent c) {
        if (!(c.getBorder() instanceof FieldBorder)) return;
        Graphics2D g = (Graphics2D) g0.create(); aa(g);
        boolean on = c.isEnabled() && (!(c instanceof javax.swing.text.JTextComponent) || ((javax.swing.text.JTextComponent) c).isEditable());
        g.setColor(on ? CARD : BAR);
        g.fill(new RoundRectangle2D.Float(0, 0, c.getWidth(), c.getHeight(), R_MD, R_MD));
        g.dispose();
    }

    static void fieldInstall(javax.swing.text.JTextComponent t) {
        if (t.getBorder() instanceof FieldBorder) t.setOpaque(false);
        t.setDisabledTextColor(MUTED);
        t.addFocusListener(new FocusAdapter() { public void focusGained(FocusEvent e) { t.repaint(); } public void focusLost(FocusEvent e) { t.repaint(); } });
    }

    public static final class FieldUi extends javax.swing.plaf.basic.BasicTextFieldUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new FieldUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); fieldInstall((javax.swing.text.JTextComponent) c); }
        @Override protected void paintSafely(Graphics g) { fieldBackground(g, getComponent()); super.paintSafely(g); }
    }

    public static final class PasswordUi extends javax.swing.plaf.basic.BasicPasswordFieldUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new PasswordUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); fieldInstall((javax.swing.text.JTextComponent) c); }
        @Override protected void paintSafely(Graphics g) { fieldBackground(g, getComponent()); super.paintSafely(g); }
    }

    public static final class FormattedUi extends javax.swing.plaf.basic.BasicFormattedTextFieldUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new FormattedUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); fieldInstall((javax.swing.text.JTextComponent) c); }
        @Override protected void paintSafely(Graphics g) { fieldBackground(g, getComponent()); super.paintSafely(g); }
    }

    /** Standard buttons (in file choosers and the few plain JButtons): the same rounded grey button as the app's own. */
    public static class ButtonUi extends javax.swing.plaf.basic.BasicButtonUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new ButtonUi(); }
        @Override protected void installDefaults(AbstractButton b) {
            super.installDefaults(b);
            b.setOpaque(false);
            b.setRolloverEnabled(true);
            b.setFocusPainted(false);
        }
        @Override public void paint(Graphics g0, JComponent c) {
            AbstractButton b = (AbstractButton) c;
            ButtonModel m = b.getModel();
            if (b.isContentAreaFilled() && c.getWidth() > 0) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                boolean main = b instanceof JButton && ((JButton) b).isDefaultButton(), sel = m.isSelected();
                Color fill = !b.isEnabled() ? BTN : main || sel ? (m.isPressed() ? ACCENT_DOWN : m.isRollover() ? ACCENT_HOVER : BTN_ON)
                        : m.isPressed() ? CARD : m.isRollover() ? BTN_HOVER : BTN;
                g.setColor(fill);
                g.fill(new RoundRectangle2D.Float(0, 0, c.getWidth(), c.getHeight(), R_MD, R_MD));
                g.dispose();
                b.setForeground(!b.isEnabled() ? MUTED : main || sel ? Color.WHITE : TEXT);
            }
            super.paint(g0, c);
        }
        @Override protected void paintButtonPressed(Graphics g, AbstractButton b) { }
        @Override protected void paintText(Graphics g, AbstractButton b, Rectangle r, String text) {
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(b.isEnabled() ? b.getForeground() : MUTED);
            FontMetrics fm = g.getFontMetrics();
            int mi = b.getDisplayedMnemonicIndex();
            javax.swing.plaf.basic.BasicGraphicsUtils.drawStringUnderlineCharAt(b, (Graphics2D) g, text, mi, r.x, r.y + fm.getAscent());
        }
    }

    public static final class ToggleUi extends ButtonUi {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new ToggleUi(); }
    }

    /** Check boxes and radio buttons without a box behind their label. */
    public static final class CheckUi extends javax.swing.plaf.basic.BasicCheckBoxUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new CheckUi(); }
        @Override protected void installDefaults(AbstractButton b) { super.installDefaults(b); b.setOpaque(false); b.setIconTextGap(8); b.setFocusPainted(false); }
        @Override protected void paintFocus(Graphics g, Rectangle t, Dimension d) { }
    }

    public static final class RadioUi extends javax.swing.plaf.basic.BasicRadioButtonUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new RadioUi(); }
        @Override protected void installDefaults(AbstractButton b) { super.installDefaults(b); b.setOpaque(false); b.setIconTextGap(8); b.setFocusPainted(false); }
        @Override protected void paintFocus(Graphics g, Rectangle t, Dimension d) { }
    }

    /** A round radio mark: an empty ring, or the accent with a white dot when chosen. */
    static final class RadioIcon implements Icon {
        public int getIconWidth() { return 18; }
        public int getIconHeight() { return 18; }
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            boolean on = c instanceof AbstractButton && ((AbstractButton) c).isSelected(), en = c == null || c.isEnabled();
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            g.setColor(on ? (en ? BTN_ON : BTN_HOVER) : CARD);
            g.fillOval(x + 1, y + 1, 16, 16);
            g.setColor(on ? (en ? BTN_ON : BTN_HOVER) : en ? TOOL_EDGE_HOVER : LINE);
            g.drawOval(x + 1, y + 1, 15, 15);
            if (on) { g.setColor(Color.WHITE); g.fillOval(x + 6, y + 6, 6, 6); }
            g.dispose();
        }
    }

    /** An empty icon that keeps menu text in one column whether or not a row has an icon. */
    static final class BlankIcon implements Icon, javax.swing.plaf.UIResource {
        final int size;
        BlankIcon(int size) { this.size = size; }
        public int getIconWidth() { return size; }
        public int getIconHeight() { return size; }
        public void paintIcon(Component c, Graphics g, int x, int y) { }
    }

    /** The tick or dot of a menu row that can be on (check and radio menu items), in the icon column. */
    static final class MarkIcon implements Icon, javax.swing.plaf.UIResource {
        final boolean radio;
        final Boolean fixed;
        MarkIcon(boolean on) { radio = false; fixed = on; }
        MarkIcon(boolean radio, Object follow) { this.radio = radio; fixed = null; }
        public int getIconWidth() { return 18; }
        public int getIconHeight() { return 18; }
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            boolean on = fixed != null ? fixed : c instanceof AbstractButton && ((AbstractButton) c).isSelected();
            if (!on) return;
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            g.setColor(c == null || c.isEnabled() ? VALUE : MUTED);
            if (radio) g.fillOval(x + 6, y + 6, 7, 7);
            else {
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawPolyline(new int[]{x + 4, x + 8, x + 14}, new int[]{y + 9, y + 13, y + 5}, 3);
            }
            g.dispose();
        }
    }

    /** The arrow of a submenu. */
    static final class ArrowIcon implements Icon, javax.swing.plaf.UIResource {
        public int getIconWidth() { return 14; }
        public int getIconHeight() { return 14; }
        public void paintIcon(Component c, Graphics g, int x, int y) { new DeskIcons("chevronr", 14, c != null && c.isEnabled() ? SUB : MUTED).paintIcon(c, g, x, y); }
    }

    /** The edge of menus and drop-down lists: a thin line and a little room above and below the rows. */
    static final class PopupBorder extends javax.swing.border.AbstractBorder implements javax.swing.plaf.UIResource {
        public Insets getBorderInsets(Component c) { return new Insets(5, 5, 5, 5); }
        public Insets getBorderInsets(Component c, Insets i) { i.set(5, 5, 5, 5); return i; }
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            g.setColor(CARD); g.fillRect(x, y, w, 5); g.fillRect(x, y + h - 5, w, 5); g.fillRect(x, y, 5, h); g.fillRect(x + w - 5, y, 5, h);
            g.setColor(LINE); g.drawRect(x, y, w - 1, h - 1);
        }
    }

    /** Lines between menu rows and in panels: one pixel, with room around it in menus. */
    public static final class MenuSep extends javax.swing.plaf.basic.BasicSeparatorUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new MenuSep(); }
        @Override public void paint(Graphics g, JComponent c) {
            boolean menu = c.getParent() instanceof JPopupMenu;
            g.setColor(menu ? LINE : LINE_SOFT);
            if (((JSeparator) c).getOrientation() == SwingConstants.VERTICAL) g.fillRect(c.getWidth() / 2, 0, 1, c.getHeight());
            else g.fillRect(menu ? 8 : 0, c.getHeight() / 2, c.getWidth() - (menu ? 16 : 0), 1);
        }
        @Override public Dimension getPreferredSize(JComponent c) {
            boolean menu = c.getParent() instanceof JPopupMenu;
            return ((JSeparator) c).getOrientation() == SwingConstants.VERTICAL ? new Dimension(1, 0) : new Dimension(0, menu ? 9 : 1);
        }
    }

    /** Menu rows: one icon column (blank when a row has no icon), so every row's text lines up; rounded hover. */
    static void menuRowInstall(JMenuItem mi, Icon mark) {
        Runnable fix = () -> {
            boolean inPopup = mi.getParent() instanceof JPopupMenu;
            Icon ic = mi.getIcon();
            if (inPopup && (ic == null || (ic instanceof BlankIcon && mark != null))) mi.setIcon(mark != null ? mark : new BlankIcon(18));
            else if (!inPopup && ic instanceof BlankIcon) mi.setIcon(null);
            boolean bar = mi.getParent() instanceof JMenuBar;
            mi.setIconTextGap(bar ? 0 : 10);
            if (bar && mi.getBorder() instanceof javax.swing.plaf.UIResource) mi.setBorder(new javax.swing.border.EmptyBorder(6, 10, 6, 10) { });
        };
        fix.run();
        mi.addHierarchyListener(e -> { if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.PARENT_CHANGED) != 0) fix.run(); });
    }

    static void menuRowBackground(Graphics g0, JMenuItem mi, Color bg) {
        Graphics2D g = (Graphics2D) g0.create(); aa(g);
        boolean bar = mi instanceof JMenu && ((JMenu) mi).isTopLevelMenu();
        if (mi.isOpaque()) { g.setColor(bar ? BAR : CARD); g.fillRect(0, 0, mi.getWidth(), mi.getHeight()); }
        ButtonModel m = mi.getModel();
        boolean lit = m.isArmed() || (mi instanceof JMenu && m.isSelected());
        if (lit && mi.isEnabled()) {
            g.setColor(BTN_HOVER);
            if (bar) g.fill(new RoundRectangle2D.Float(1, 3, mi.getWidth() - 2, mi.getHeight() - 6, R_SM + 2, R_SM + 2));
            else g.fill(new RoundRectangle2D.Float(0, 0, mi.getWidth(), mi.getHeight(), R_SM + 2, R_SM + 2));
        }
        g.dispose();
    }

    public static final class MenuItemUi extends javax.swing.plaf.basic.BasicMenuItemUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new MenuItemUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); menuRowInstall((JMenuItem) c, null); }
        @Override protected void paintBackground(Graphics g, JMenuItem mi, Color bg) { menuRowBackground(g, mi, bg); }
    }

    public static final class CheckMenuUi extends javax.swing.plaf.basic.BasicCheckBoxMenuItemUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new CheckMenuUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); menuRowInstall((JMenuItem) c, new MarkIcon(false, null)); }
        @Override protected void paintBackground(Graphics g, JMenuItem mi, Color bg) { menuRowBackground(g, mi, bg); }
    }

    public static final class RadioMenuUi extends javax.swing.plaf.basic.BasicRadioButtonMenuItemUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new RadioMenuUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); menuRowInstall((JMenuItem) c, new MarkIcon(true, null)); }
        @Override protected void paintBackground(Graphics g, JMenuItem mi, Color bg) { menuRowBackground(g, mi, bg); }
    }

    public static final class MenuUi extends javax.swing.plaf.basic.BasicMenuUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new MenuUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); menuRowInstall((JMenuItem) c, null); }
        @Override protected void paintBackground(Graphics g, JMenuItem mi, Color bg) { menuRowBackground(g, mi, bg); }
    }

    public static final class MenuBarUi extends javax.swing.plaf.basic.BasicMenuBarUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new MenuBarUi(); }
        @Override public void installUI(JComponent c) { super.installUI(c); c.setOpaque(true); c.setBackground(BAR); c.setBorder(new javax.swing.border.CompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE_SOFT), new EmptyBorder(1, 6, 1, 6))); }
        @Override public void update(Graphics g, JComponent c) { g.setColor(BAR); g.fillRect(0, 0, c.getWidth(), c.getHeight()); paint(g, c); }
    }

    /** Sliders: a thin track filled in the accent up to a white knob. */
    public static final class FlatSlider extends javax.swing.plaf.basic.BasicSliderUI {
        public FlatSlider(JSlider s) { super(s); }
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new FlatSlider((JSlider) c); }
        @Override public void installUI(JComponent c) { super.installUI(c); c.setOpaque(false); c.setFocusable(false); }
        @Override public void paintTrack(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            boolean en = slider.isEnabled();
            if (slider.getOrientation() == SwingConstants.HORIZONTAL) {
                int y = trackRect.y + trackRect.height / 2 - 2;
                g.setColor(BTN_HOVER); g.fillRoundRect(trackRect.x, y, trackRect.width, 4, 4, 4);
                g.setColor(en ? ACCENT : MUTED); g.fillRoundRect(trackRect.x, y, thumbRect.x + thumbRect.width / 2 - trackRect.x, 4, 4, 4);
            } else {
                int x = trackRect.x + trackRect.width / 2 - 2, ty = thumbRect.y + thumbRect.height / 2;
                g.setColor(BTN_HOVER); g.fillRoundRect(x, trackRect.y, 4, trackRect.height, 4, 4);
                g.setColor(en ? ACCENT : MUTED); g.fillRoundRect(x, ty, 4, trackRect.y + trackRect.height - ty, 4, 4);
            }
            g.dispose();
        }
        @Override public void paintThumb(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            int d = 14, x = thumbRect.x + (thumbRect.width - d) / 2, y = thumbRect.y + (thumbRect.height - d) / 2;
            g.setColor(slider.isEnabled() ? Color.WHITE : SUB); g.fillOval(x, y, d, d);
            g.dispose();
        }
        @Override public void paintFocus(Graphics g) { }
        @Override public void paintTicks(Graphics g) { }
        @Override protected Dimension getThumbSize() { return new Dimension(16, 16); }
    }

    /** Progress bars: a slim rounded track with the accent fill. */
    public static final class FlatProgress extends javax.swing.plaf.basic.BasicProgressBarUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new FlatProgress(); }
        @Override public void installUI(JComponent c) { super.installUI(c); c.setOpaque(false); c.setBorder(BorderFactory.createEmptyBorder()); }
        @Override public Dimension getPreferredSize(JComponent c) { Dimension d = super.getPreferredSize(c); if (progressBar.getOrientation() == SwingConstants.HORIZONTAL && !progressBar.isStringPainted()) d.height = 6; return d; }
        @Override protected void paintDeterminate(Graphics g0, JComponent c) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            int w = c.getWidth(), h = Math.min(c.getHeight(), 6), y = (c.getHeight() - h) / 2;
            g.setColor(BTN_HOVER); g.fillRoundRect(0, y, w, h, h, h);
            int fw = (int) Math.round(w * progressBar.getPercentComplete());
            if (fw > 0) { g.setColor(ACCENT); g.fillRoundRect(0, y, Math.max(h, fw), h, h, h); }
            g.dispose();
            if (progressBar.isStringPainted()) paintString(g0, 0, 0, w, c.getHeight(), fw, c.getInsets());
        }
        @Override protected void paintIndeterminate(Graphics g0, JComponent c) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            int w = c.getWidth(), h = Math.min(c.getHeight(), 6), y = (c.getHeight() - h) / 2;
            g.setColor(BTN_HOVER); g.fillRoundRect(0, y, w, h, h, h);
            Rectangle r = getBox(null);
            if (r != null) { g.setClip(new RoundRectangle2D.Float(0, y, w, h, h, h)); g.setColor(ACCENT); g.fillRoundRect(r.x, y, r.width, h, h, h); }
            g.dispose();
        }
    }

    /** Number boxes: the same rounded field as text fields, with small up and down chevrons. */
    public static final class FlatSpinner extends javax.swing.plaf.basic.BasicSpinnerUI {
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new FlatSpinner(); }
        @Override protected void installDefaults() {
            super.installDefaults();
            spinner.setOpaque(false);
            spinner.setBorder(new FieldBorder() {
                public Insets getBorderInsets(Component c) { return new Insets(4, 8, 4, 4); }
                public Insets getBorderInsets(Component c, Insets i) { i.set(4, 8, 4, 4); return i; }
            });
        }
        @Override protected JComponent createEditor() { JComponent e = super.createEditor(); style(e); return e; }
        @Override protected void replaceEditor(JComponent o, JComponent n) { super.replaceEditor(o, n); style(n); }
        void style(JComponent e) {
            e.setOpaque(false);
            if (e instanceof JSpinner.DefaultEditor) {
                JFormattedTextField t = ((JSpinner.DefaultEditor) e).getTextField();
                t.setBorder(new EmptyBorder(2, 2, 2, 2));
                t.setOpaque(false);
                t.setForeground(TEXT);
                t.addFocusListener(new FocusAdapter() { public void focusGained(FocusEvent ev) { spinner.repaint(); } public void focusLost(FocusEvent ev) { spinner.repaint(); } });
            }
        }
        @Override protected Component createNextButton() { Component b = arrow("chevronu"); installNextButtonListeners(b); return b; }
        @Override protected Component createPreviousButton() { Component b = arrow("chevron"); installPreviousButtonListeners(b); return b; }
        JButton arrow(String icon) {
            JButton b = new JButton(icon(icon, 12, SUB));
            b.setContentAreaFilled(false);
            b.setBorder(new EmptyBorder(0, 4, 0, 4));
            b.setFocusable(false);
            b.setPreferredSize(new Dimension(20, 12));
            return b;
        }
        @Override public void paint(Graphics g0, JComponent c) {
            Graphics2D g = (Graphics2D) g0.create(); aa(g);
            g.setColor(c.isEnabled() ? CARD : BAR);
            g.fill(new RoundRectangle2D.Float(0, 0, c.getWidth(), c.getHeight(), R_MD, R_MD));
            g.dispose();
            super.paint(g0, c);
        }
    }

    /** Tabs: plain labels on the bar, the chosen one in full white with an accent line under it; a divider below. */
    public static final class Tabs extends javax.swing.plaf.basic.BasicTabbedPaneUI {
        int hoverTab = -1;
        public static javax.swing.plaf.ComponentUI createUI(JComponent c) { return new Tabs(); }
        @Override protected void installDefaults() {
            super.installDefaults();
            tabInsets = new Insets(9, 14, 9, 14);
            selectedTabPadInsets = new Insets(0, 0, 0, 0);
            tabAreaInsets = new Insets(4, 8, 0, 8);
            contentBorderInsets = new Insets(1, 0, 0, 0);
            tabPane.setOpaque(true);
            tabPane.setBackground(BAR);
            tabPane.setForeground(SUB);
        }
        @Override protected void installListeners() {
            super.installListeners();
            tabPane.addMouseMotionListener(new MouseMotionAdapter() {
                public void mouseMoved(MouseEvent e) { int t = tabForCoordinate(tabPane, e.getX(), e.getY()); if (t != hoverTab) { hoverTab = t; tabPane.repaint(); } }
            });
            tabPane.addMouseListener(new MouseAdapter() { public void mouseExited(MouseEvent e) { hoverTab = -1; tabPane.repaint(); } });
        }
        @Override protected int calculateTabHeight(int placement, int index, int fontHeight) { return fontHeight + tabInsets.top + tabInsets.bottom + 2; }
        @Override protected int getTabLabelShiftY(int p, int i, boolean s) { return 0; }
        @Override protected int getTabLabelShiftX(int p, int i, boolean s) { return 0; }
        @Override protected void paintTabBackground(Graphics g0, int p, int i, int x, int y, int w, int h, boolean sel) {
            if (i == hoverTab && !sel) {
                Graphics2D g = (Graphics2D) g0.create(); aa(g);
                g.setColor(BTN); g.fill(new RoundRectangle2D.Float(x + 2, y + 3, w - 4, h - 8, R_SM + 2, R_SM + 2)); g.dispose();
            }
        }
        @Override protected void paintTabBorder(Graphics g, int p, int i, int x, int y, int w, int h, boolean sel) {
            if (sel) { g.setColor(ACCENT); g.fillRect(x + 8, y + h - 2, w - 16, 2); }
        }
        @Override protected void paintFocusIndicator(Graphics g, int p, Rectangle[] r, int i, Rectangle ir, Rectangle tr, boolean sel) { }
        @Override protected void paintText(Graphics g, int p, Font font, FontMetrics fm, int i, String title, Rectangle tr, boolean sel) {
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(font);
            g.setColor(!tabPane.isEnabledAt(i) ? MUTED : sel || i == hoverTab ? TEXT : SUB);
            g.drawString(title, tr.x, tr.y + fm.getAscent());
        }
        @Override protected void paintContentBorder(Graphics g, int p, int sel) {
            Rectangle r = getTabAreaBounds();
            g.setColor(LINE_SOFT);
            g.fillRect(0, r.y + r.height, tabPane.getWidth(), 1);
        }
        Rectangle getTabAreaBounds() {
            int h = calculateTabAreaHeight(tabPane.getTabPlacement(), runCount, maxTabHeight);
            return new Rectangle(0, 0, tabPane.getWidth(), h);
        }
    }
}
