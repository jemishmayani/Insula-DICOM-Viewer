/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Describes every tool on the desktop, grouped by window, with search; and the keyboard and mouse reference. */
final class DeskGuide {
    static final String MOD = DeskPlatform.isMac() ? "Cmd" : "Ctrl";
    // Section rows start with "#"; tool rows are {icon, name, description}
    static final String[][] G = {
            {"#", "Library", "The main window: your studies, albums, and transfers."},
            {"import", "Import", "Files or ZIPs (including study sets), a folder, CD, or USB drive (all DICOM files inside are found), a download link, a hospital PACS, or the demo study. You can also drop files and folders onto the window, or open DICOM files with Insula from your file manager."},
            {"file", "Study card", "Patient, age/sex, description, series and file counts, source institution, date, size, and modality. Double-click or press Enter to open. Right-click for details, albums, study set export, anonymized export, showing the files, or delete. Select several with Ctrl or Shift to act on them together."},
            {"search", "Search", MOD + "+F. Filters by patient name, ID, description, accession number, modality, date, or series description."},
            {"chevron", "Sort", "Newest, oldest, patient name, modality, or size."},
            {"album", "Albums", "Collections you make, such as teaching files or one patient's follow-ups. A study can be in several. Right-click an album to rename, delete, or export it as a study set."},
            {"download", "Transfers", "What's running now (imports, PACS downloads, exports), each with Show and Cancel, and a log with sizes, speeds, and the reason for any failure. A progress window's Minimise keeps the task running as a small pill at the bottom of the window; click the pill to show it again."},
            {"cube", "Demo study", "A synthetic CT head phantom with a prior and a current study (no real patient), to try every tool. Delete it like any study."},

            {"#", "Viewer", "Reading one study. Each study opens in its own window."},
            {"sidebar", "Series panel", "On the left: the patient and study at the top (click for details), then a card per series with its number and name, a thumbnail, the modality, image count, and numbered badges for the viewports showing it. The series in the selected viewport has a blue border. Click a card to show it in the selected viewport, or drag it onto any viewport. Right-click for MPR, 3D, Study quality, DICOM tags, or anonymized export. Panel in the toolbar hides or shows it; More › Series cards changes their size. Left and Right arrow keys step through series."},
            {"chevron", "Viewport header", "Shows the series number, name, and image count. Click it to choose another series of this study, or one from another study (shown in amber with its date). Drag the header onto another viewport to swap the two. The square button maximizes the viewport; double-clicking the header does the same."},
            {"tools", "Toolbar", "Tools are grouped: view (Panel, Layout, Movie), mouse tools (Stack, WL, Zoom, Pan, Tri), marks (Measure, ROI, Annotate), image (Rotate, Sync, Scout), study (Smart, DSA, Compare, MPR/3D), then Tools, Reset, Export, and More. A small arrow next to a button opens its menu (or right-click the button). Tools shows every tool at once. In narrow windows the labels hide and the icons stay."},
            {"info", "Overlay", "Patient details at top left, study details at top right, WL and WW at bottom left, SE and IM at bottom right. Letters on the edges show orientation: A anterior, P posterior, R right, L left, H head, F feet. Turn the text off in More."},
            {"move", "Mouse", "Wheel: scroll through images (Shift+wheel: 5 at a time). Right-drag: window and level, whatever the tool. Middle-drag: pan. " + MOD + "+wheel: zoom at the pointer. Double-click: fit the image. Drag along the right edge: jump anywhere in the series. Right-click without dragging: context menu."},
            {"smart", "Smart", "Tools suited to the study, recognized from its description, body part, and protocol. A cervical spine CT offers bone and soft tissue windows, MPR planes, and CVJ measurements (ADI, BDI, Chamberlain, McGregor); brain CT offers brain, subdural, and stroke windows, midline shift, and hematoma volume; CTA offers MIP, MinIP, and 3D. The button shows the recognized type."},
            {"layers", "Stack, WL, Pan, Zoom", "What the left mouse button does: scroll through images, set the window, move, or zoom. Keys S, W, P, Z. WL's menu has the presets, Invert, and Same window in every viewport. Zoom's menu has the Magnifier (G: a loupe while you hold the button), Fit, Actual pixels (1:1), 2× and 4×."},
            {"tri", "Tri: triangulation (T)", "Click or drag on an image: every other viewport showing the same scan (same frame of reference) jumps to the slice through that point and marks it with a green ring. Works across planes, for example from an axial to a sagittal series."},
            {"crossref", "Scout", "Reference lines: where the other viewports' slices cut this image. Its menu shows the current slice only, or the first and last slices too (dotted), or turns them off."},
            {"sync", "Sync", "Scroll viewports together (on by default). Its menu has Align linked viewports here and Same window in every viewport."},
            {"rotate", "Rotate", "Rotates 90° clockwise (Shift+R). Its menu rotates left or 180°, flips horizontally or vertically, or returns to the original orientation."},
            {"grid", "1 cm grid", "More › 1 cm grid, or Tools › Grid: squares of 1 cm over images with pixel spacing."},
            {"sliders", "Window presets", "The strip along the bottom shows presets chosen for the study type (CT only), plus Default and Full range; keys 1 to 9 choose them, 0 returns to the file's window. Presets › or right-click lists all of them. From the file… lists the other windows and contrast curves (VOI LUTs) stored in the image. The setting is remembered for each series."},
            {"movie", "Movie", "Plays the series (Space). Back and Next on either side step one frame (comma and full stop). The arrow next to Movie sets the speed (frames per second, or Recorded: runs that record their timing play as acquired, including variable frame rates) and the mode: Loop starts again after the last frame; Rock plays forwards then backwards, useful for angiography runs."},
            {"server", "Classic PACS", "PACS servers can use dicom://PACS_AE@host:port: search, download (C-GET or C-MOVE), and send like DICOMweb. Use dicoms:// for DICOM over TLS (port 2762 if none is given). Settings › PACS › Receive images lets a PACS or modality send to Insula."},
            {"save", "CD or USB", "Library › study menu › Export to CD or USB: a DICOMDIR file-set other viewers read, with a copy of Insula on Windows."},
            {"layers", "PET/CT fusion", "More › Fusion: PET or SPECT in colour over CT or MR on any plane, with opacity, colours, an SUV window, and the SUV under the probe."},
            {"dsa", "DSA magic mask", "In the DSA bar: Magic mask picks and lines up the best mask frame; Side by side shows native and subtracted runs together."},
            {"movie", "3D videos", "3D › Capture › Video: add keyframes and save an AVI that moves smoothly between them, or a full turn from one view."},
            {"probe", "PET SUV", "On PET with the patient's weight and injected dose, the probe shows SUV (body weight) and regions show SUVmax and SUVmean."},
            {"ellipse", "Time–intensity curve", "Draw a region on a run of frames or a dynamic stack, then ROI › Time–intensity curve: mean over time, peak, time to peak, area, and CSV."},
            {"contrast", "Display filters", "Window › Display filter: smooth, sharpen, or edge enhance. Display only; measurements use the original pixels."},
            {"layers", "Mixed series", "Series that mix localizers, orientations, echoes, or b-values are shown as separate stacks. Files are unchanged."},
            {"lock", "Password-protected ZIP", "Anonymized exports can be encrypted with AES-256 (opens in Windows, 7-Zip, macOS). Send the password separately."},
            {"link", "Open from other programs", "Insula --study <UID>, --accession <number> [--patient <ID>], or insula://open?accession=… links open a study; a second launch hands over to the open window."},
            {"lay3v", "MPR in the viewer", "MPR shows the original series beside its other two planes in this window; its arrow offers two views or one plane. The A, C, and S buttons on a viewport switch its plane (the dot marks the acquired plane). Reference lines, Tri, and spine labels work across planes. Adv. MPR opens the full MPR window (oblique, slabs, curved)."},
            {"lay4", "Layout panel", "Image: consecutive images of one series side by side, scrolled together. Series: viewports of different series. Study: this study beside the patient's other studies. Save as default makes this modality and study type open the same way; Reload default applies it again."},
            {"layers", "Spine and rib labels (Beta)", "More › Spine and rib labels numbers the vertebrae and ribs on CT and shows them on every plane. Move every label up or down a level if the count is off (extra or missing ribs, transitional vertebrae). Assistive only: check the level yourself."},
            {"rotate", "Rotate", "The Rotate tool turns the image freely as you drag round it (Shift snaps to 15°). The arrow: 90° left or right, 180°, flips, or an exact angle."},
            {"clean", "Clean view", "More › Clean view (Shift+C) hides all text, the scale bar, and reference lines, for screenshots and teaching. Measurements stay. More › Scale bar shows or hides the bar at the right edge of calibrated images."},
            {"dsa", "DSA (subtraction)", "For angiography (XA) and fluoroscopy (RF) runs: shows each frame minus a mask frame, so only the contrast-filled vessels remain (Shift+S). Runs whose file asks for subtraction open subtracted. The row above the presets shows the mask: from the file, or frame 1. Use this frame (Shift+M) makes the frame on screen the mask; Add to mask (Shift+A) averages it over more frames. Auto shift lines the mask up with the frame to remove movement artefacts; Drag shift lets you move it by hand, and Alt+arrows move it a quarter pixel (Alt+Shift+arrows: 1 pixel). Landmark blends some anatomy back in. Log subtracts logarithms of the X-ray intensity, as angiography systems do; it is on when the file stores intensities (Pixel Intensity Relationship LIN). Reset returns to the file's settings."},
            {"compare", "Compare", "Shows a prior or later study of the same patient side by side, with the best-matching series, scrolling together."},
            {"lay4", "Layout", "Hover over the grid to choose rows and columns, up to 4 × 4 viewports, or pick a common layout. Empty viewports fill with the next series. " + MOD + "+1 to 9 selects a viewport."},
            {"link", "Linking and Align", "With two or more viewports, Sync keeps them on the same anatomy while you scroll; within a study, positions match exactly, across studies stacks are lined up by their centres. If two studies don't line up, scroll each to the same anatomy and choose Align in Sync's menu."},
            {"reset", "Reset", "Resets zoom, pan, rotation, flips, inversion, and window in all viewports, and forgets the remembered window."},
            {"share", "Export", "Copy the image (" + MOD + "+C) to paste into a document or message, save it as PNG (" + MOD + "+S) or JPEG, export key images as a PDF, export the series as an anonymized ZIP, or the study as a study set."},
            {"menu", "More", "Study quality, study details, DICOM tags, the series panel and card size, annotations, measurements, the 1 cm grid, overlay text, teacher mode, and this guide."},
            {"quality", "Study quality", "How well the series can be read, reformatted, and measured: slice spacing and gaps, pixel size, voxel shape, compression, tube settings, dose, kernel, contrast, and measured noise. Green is good, amber limits some uses, red limits most."},
            {"teacher", "Teacher mode", "Hides the patient's name and IDs on screen and in exports, for teaching or presenting."},
            {"tags", "DICOM tags", "Every tag in the current image, with a filter."},

            {"#", "Measurement tools", "In the viewer: Measure, ROI, and Annotate in the toolbar (the arrow next to each lists its tools; the button keeps the last one you used), and Tools. In MPR: the column on the right. Measurements on stored series are saved automatically and travel with study sets (the phone app shows them too)."},
            {"select", "Select and edit (M)", "Click a measurement to select it. Drag a white handle to reshape it, or drag the measurement itself to move it. With any drawing tool, a selected measurement can also be dragged."},
            {"length", "Length (L)", "Drag between two points. Millimetres or centimetres from the pixel spacing, or pixels if the image isn't calibrated."},
            {"angle", "Angle (A)", "Drag the first arm from its end to the vertex, then click or drag to place the second arm."},
            {"cobb", "Cobb angle (C)", "Drag a line along one endplate, then a second along the other."},
            {"curve", "Curve length (U)", "Drag along a curved structure; shows the length along the path."},
            {"ratio", "Ratio of two lengths, and CTR", "Draw the first line, then the second; shows both and first ÷ second. Cardiothoracic ratio (Measure's menu) labels it CTR: draw the widest heart diameter, then the widest inner chest diameter."},
            {"ptline", "Point to line (D)", "Draw a reference line, then click a point: shows the perpendicular distance. Used for midline shift and the Chamberlain and McGregor lines."},
            {"abc", "Hematoma volume (B)", "Draw the longest diameter (A), then the widest at right angles (B), then enter how many slices show the hematoma. Volume = A x B x C / 2, in mL."},
            {"ellipse", "Ellipse ROI (E)", "Area, mean, standard deviation, minimum, maximum, and pixel count. For CT the values are in HU."},
            {"circle", "Circle ROI (O)", "Drag from the centre outwards; the same statistics as the ellipse. The circle is round in millimetres, also on images with non-square pixels."},
            {"rect", "Rectangle ROI (R)", "Same as the ellipse, with a rectangle."},
            {"freehand", "Freehand or polygon ROI (H)", "Drag round a region; it closes when you let go. Or click the corners of a polygon and double-click (or click the first corner) to close it. Area, mean, standard deviation, minimum, and maximum inside, in mm² on calibrated images, also on MPR planes."},
            {"probe", "Pixel value (V)", "Click or drag to read the value under the point (HU for CT, RGB for colour images)."},
            {"arrow", "Arrow with label (N)", "Drag from the point of interest outward, then type an optional label."},
            {"text", "Text (Shift+N)", "Click where the text goes, then type it."},
            {"eraser", "Eraser (X)", "Click a measurement to remove it."},
            {"undo", "Undo (" + MOD + "+Z)", "Reverses the last change on this image."},
            {"star", "Key image (K)", "Marks or unmarks the current image as key. Export key images as a PDF from Export."},
            {"clearimg", "Clear marks on this image", "Removes all measurements and annotations on the image. Undo brings them back."},
            {"trash", "Selected measurement", "A bar at the bottom shows the result with Edit label (arrows), Duplicate (" + MOD + "+D), Delete (Delete key), and Deselect (Esc)."},
            {"length", "Measurement shortcuts", "From Smart: ADI, BDI, canal diameter, vertebral body height, Cobb, midline shift, Chamberlain, McGregor, and hematoma volume. A bar explains where to measure; the result is labelled and shown with a commonly cited reference value, for guidance only."},

            {"#", "MPR", "Multiplanar reconstruction in its own window, from the toolbar, More, Smart, or a series' right-click menu."},
            {"target", "Crosshair (T)", "Drag near the centre to move through the volume. Drag a coloured line near its dot to tilt planes (oblique MPR). Link chooses whether both other planes turn together or only the one you drag."},
            {"layers", "Scroll, Window, Pan", "As in the viewer. The wheel always pages through a plane and right-drag always sets the window, linked across planes unless you turn that off at the bottom."},
            {"curve", "Curve", "Click points along a vessel, the spinal canal, or a dental arch. The fourth view shows the curved reformat straightened out; scroll it to shift the curve sideways."},
            {"lay4", "Layouts", "Four views with 3D, three planes with axial on top, or the selected view only. Defaults are in Settings › MPR."},
            {"layers", "Slab", "Thin, MIP (vessels and nodules), MinIP (airways), or Average (smooths noise), 2 to 80 mm thick. Dashed lines show the slab edges."},
            {"cube", "3D view", "MIP, Bone, Soft tissue, or Vessels. Drag to rotate; with the Window tool, dragging changes which densities are visible."},
            {"save", "Save", "Reformats the whole volume along a plane at the spacing you choose and stores it as a DICOM series in the same study."},
            {"reset", "Reset", "Returns to straight axial, coronal, and sagittal planes and resets the 3D view."},

            {"#", "3D VRT (Beta)", "Volume rendering with automatic tissue separation. Beta: separation is rule-based and can be wrong, so check results and correct them with Tissues, Pick, and Cut; not for diagnosis."},
            {"orbit", "Mouse", "Drag to rotate, wheel to zoom, right-drag or Shift+drag to move, double-click for the front view. On a computer, 3D uses the graphics card when it passes a one-time test, otherwise the processor on all its cores (a quick image while you drag, a sharp one when you let go). Display › Graphics card switches it."},
            {"tissue", "Automatic tissue separation", "Contrast CT is split into skin and fat, organs and soft tissue, vessels and heart chambers, bone, lungs, and calcium, with thresholds measured from the scan. The CT table is removed. For cardiac CTA the heart is isolated automatically; Undo shows everything again."},
            {"sliders", "Presets", "Coronary CTA, vessels only, bones, all tissues, lungs and airways, vessel MIP, and skin surface."},
            {"tissue", "Tissues", "For each class: show or hide it, click its colour to change it (double-click for any colour), and set opacity and the density range. You can rerun the separation with your own thresholds, or isolate the heart."},
            {"select", "Pick (K)", "Click a structure to hide it, show only it, or move it to another class."},
            {"scissors", "Cut (C)", "Drag around a region, then remove it, keep only it, or reclassify it, through the full depth as seen from your view."},
            {"crop", "Clip, Views, Spin", "Clip cuts slabs from each side; Views gives standard directions; Spin (Space) turns the volume continuously."},
            {"brightness", "Display", "Rendering mode (VRT, MIP, MinIP, Surface), MIP window, lighting, background, and quality (High, Standard, Low)."},
            {"camera", "Capture", "Save or copy the image, add it to the study as a DICOM image, or add a 36-view rotation series."},
            {"save", "Sessions", "Saves everything, including cuts, inside the study as \"Insula 3D VRT states\", to continue later, also on the phone app through a study set."},

            {"#", "PACS", "From the library's PACS button or Import › DICOM query."},
            {"server", "Profiles", "One per institution: name, DICOMweb address, and sign-in (username and password, access token, hospital sign-in, or none). Hospital sign-in opens the hospital's own sign-in page in your browser. Certificates adds the hospital's CA and a client certificate (.p12) when the PACS asks for one. Test connection checks the details and finds the DICOMweb path. Passwords are encrypted with a key kept only on this computer."},
            {"search", "Search", "By patient name, ID, date or range, and modality; date shortcuts fill in today, yesterday, or the last 7 or 30 days. Search one profile or all at once."},
            {"download", "Download", "Double-click a result. Whole series are fetched together, with progress, size, and speed; you can cancel. The study remembers where it came from."},

            {"#", "Settings", "From the gear button or File › Settings."},
            {"speed", "Viewer", "Default loop speed, remembering window settings, and teacher mode."},
            {"lay3v", "MPR", "Default layout, 3D view style, and whether plane rotation is linked."},
            {"eye", "Hide patient details in exports", "Leaves names and IDs out of saved, copied, and PDF images."},
            {"export", "Backup and transfer", "Export or import settings (PACS passwords only with a passphrase), and study sets. Files are interchangeable with the phone app."},
            {"trash", "Delete all studies", "Removes every study and its measurements from this computer."},
            {"info", "About", "Version, Check for updates (contacts GitHub only when you click it, and installs an update only if its published checksum matches), links, licences, and contact."},
    };

    static JDialog dialog;

    static void open(Component parent) {
        if (dialog != null && dialog.isDisplayable()) { dialog.toFront(); return; }
        JDialog d = new JDialog(DeskUi.owner(parent), "Guide to every tool", Dialog.ModalityType.MODELESS);
        dialog = d;
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(DeskUi.BAR);
        root.setBorder(new EmptyBorder(14, 16, 12, 16));
        JTextField q = DeskUi.field("Search the guide");
        root.add(q, BorderLayout.NORTH);
        JPanel list = DeskUi.col();
        list.setOpaque(true);
        list.setBackground(DeskUi.BAR);
        JScrollPane sp = DeskUi.scroll(list);
        sp.getViewport().setBackground(DeskUi.BAR);
        root.add(sp, BorderLayout.CENTER);
        boolean[] open = new boolean[64];
        open[0] = true;
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAll();
            String s = q.getText().trim().toLowerCase(Locale.ROOT);
            int sec = -1;
            String[] head = null;
            List<String[]> rows = new ArrayList<>();
            List<Object[]> sections = new ArrayList<>();
            for (String[] r : G) {
                if (r[0].equals("#")) { if (head != null) sections.add(new Object[]{head, rows, sec}); head = r; rows = new ArrayList<>(); sec++; }
                else rows.add(r);
            }
            if (head != null) sections.add(new Object[]{head, rows, sec});
            int shown = 0;
            for (Object[] o : sections) {
                String[] h = (String[]) o[0];
                @SuppressWarnings("unchecked") List<String[]> rs = (List<String[]>) o[1];
                int idx = (Integer) o[2];
                List<String[]> match = new ArrayList<>();
                for (String[] r : rs) if (s.isEmpty() || (r[1] + " " + r[2] + " " + h[1]).toLowerCase(Locale.ROOT).contains(s)) match.add(r);
                if (match.isEmpty()) continue;
                boolean expanded = !s.isEmpty() || open[idx];
                DeskUi.Row hr = new DeskUi.Row(expanded ? "chevron" : "chevronr", h[1], h[2], () -> { open[idx] = !open[idx]; fill[0].run(); });
                hr.setAlignmentX(0);
                list.add(hr);
                if (expanded) for (String[] r : match) {
                    JPanel row = new JPanel(new BorderLayout(14, 0));
                    row.setOpaque(false);
                    row.setBorder(new EmptyBorder(6, 34, 6, 8));
                    JLabel ic = new JLabel(DeskUi.icon(r[0], 22, DeskUi.ACCENT));
                    ic.setVerticalAlignment(SwingConstants.TOP);
                    row.add(ic, BorderLayout.WEST);
                    JLabel t = new JLabel("<html><div style='width:500px'><b>" + DeskUi.esc(r[1]) + "</b><br><span style='color:#B4B4B8'>" + DeskUi.esc(r[2]) + "</span></div></html>");
                    t.setFont(DeskUi.font(13.5f, Font.PLAIN));
                    t.setForeground(DeskUi.TEXT);
                    row.add(t, BorderLayout.CENTER);
                    row.setAlignmentX(0);
                    row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
                    list.add(row);
                    shown++;
                }
            }
            if (list.getComponentCount() == 0) { JLabel n = DeskUi.label("Nothing matches. Try another word.", 14, DeskUi.SUB); n.setBorder(new EmptyBorder(20, 8, 0, 0)); list.add(n); }
            list.revalidate();
            list.repaint();
            SwingUtilities.invokeLater(() -> sp.getVerticalScrollBar().setValue(0));
        };
        q.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { fill[0].run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { fill[0].run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { fill[0].run(); }
        });
        fill[0].run();
        JPanel foot = new JPanel(new BorderLayout());
        foot.setOpaque(false);
        foot.add(DeskUi.btn("Keyboard and mouse", "help", e -> shortcuts(d)), BorderLayout.WEST);
        foot.add(DeskUi.btn("Online user guide", "file", e -> DeskActions.browse(DeskAbout.DOCS + "USER_GUIDE.md")), BorderLayout.EAST);
        root.add(foot, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setSize(700, 720);
        d.setLocationRelativeTo(DeskUi.owner(parent));
        d.setVisible(true);
    }

    static final String[][] KEYS = {
            {"#", "Library"},
            {MOD + "+O", "Import files or ZIPs"}, {MOD + "+Shift+O", "Import a folder, CD, or USB drive"}, {MOD + "+Shift+P", "Search a PACS"},
            {MOD + "+F", "Search the library"}, {"Enter", "Open the selected study"}, {"Delete", "Delete the selected studies"},
            {MOD + "+E", "Export a study set"}, {MOD + "+1 / 2 / 3", "Studies, Albums, Transfers"}, {"F1", "This guide"},
            {"#", "Viewer: mouse"},
            {"Wheel", "Next or previous image (Shift: 5 at a time)"}, {"Right-drag", "Window: sideways for contrast, up or down for brightness"},
            {"Middle-drag", "Pan"}, {MOD + "+wheel", "Zoom at the pointer"}, {"Double-click", "Fit the image"}, {"Right edge", "Drag to jump anywhere in the series"},
            {"Right-click", "Context menu: presets, invert, rotate, flip, key image, copy, save, tags"},
            {"#", "Viewer: keys"},
            {"Up / Down", "Previous or next image"}, {"Page Up / Down", "10 images"}, {"Home / End", "First or last image"},
            {"Left / Right", "Previous or next series"}, {"Space", "Play or pause"}, {", / .", "Previous or next frame"}, {"Shift+C", "Clean view: hide overlays"}, {"1 to 9", "Window presets for the study type"}, {"0", "The file's window"},
            {"S W P Z", "Scroll, Window, Pan, Zoom tool"}, {"M", "Select and edit"},
            {"L A C D B", "Length, Angle, Cobb, Point to line, Hematoma volume"}, {"E R V N X", "Ellipse, Rectangle, Pixel value, Arrow, Eraser"},
            {"O H U", "Circle, Freehand, Curve length"}, {"Shift+N", "Text"}, {"T", "Triangulation"}, {"G", "Magnifier"},
            {"Shift+S", "Subtraction (DSA) on or off"}, {"Shift+M / Shift+A", "DSA: this frame as the mask, or add it to the mask"}, {"Alt+arrows", "DSA: move the mask ¼ pixel (with Shift: 1 pixel)"},
            {"K", "Mark or unmark key image"}, {"I", "Invert"}, {"F", "Fit"}, {"Shift+R", "Rotate 90°"}, {"Shift+H / Shift+V", "Flip horizontally or vertically"},
            {MOD + "+Z", "Undo on this image"}, {"Delete", "Delete the selected measurement"}, {MOD + "+D", "Duplicate it"}, {"Esc", "Cancel drawing, deselect, or back to scrolling"},
            {MOD + "+C", "Copy the image"}, {MOD + "+S", "Save the image as PNG"}, {MOD + "+1 to 9", "Select viewport"}, {MOD + "+W", "Close the window"},
            {"#", "MPR"},
            {"T", "Crosshair tool"}, {"Wheel", "Page through a plane"}, {"Up / Down", "Page through the selected plane"}, {MOD + "+1 to 4", "Select a view"},
            {"#", "3D VRT"},
            {"Drag", "Rotate"}, {"Wheel", "Zoom"}, {"Right-drag or Shift+drag", "Move"}, {"Double-click", "Front view"},
            {"R K C", "Rotate, Pick, Cut"}, {"Space", "Spin"}, {MOD + "+Z", "Undo"}, {"Esc", "Cancel a cut, or back to Rotate"},
    };

    static void shortcuts(Component parent) {
        JPanel c = new JPanel(new GridBagLayout());
        c.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(3, 0, 3, 18);
        int y = 0;
        for (String[] k : KEYS) {
            g.gridy = y++;
            if (k[0].equals("#")) {
                g.gridx = 0; g.gridwidth = 2;
                JLabel h = DeskUi.heading(k[1]);
                c.add(h, g);
                g.gridwidth = 1;
                continue;
            }
            g.gridx = 0;
            JLabel key = DeskUi.label(k[0], 13, DeskUi.VALUE);
            key.setFont(DeskUi.font(13, Font.BOLD));
            c.add(key, g);
            g.gridx = 1;
            c.add(DeskUi.label(k[1], 13.5f, DeskUi.TEXT), g);
        }
        JScrollPane sp = DeskUi.scroll(c);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setPreferredSize(new Dimension(620, 620));
        DeskUi.dialog(parent, "Keyboard and mouse", sp);
    }
}
