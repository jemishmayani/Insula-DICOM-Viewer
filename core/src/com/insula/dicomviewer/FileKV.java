/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Settings stored as a JSON file (desktop and tests). Writes go to a temporary file first, then replace the old one. */
public final class FileKV implements KV {
    final File file;
    final Map<String, Object> map = new LinkedHashMap<>();

    public FileKV(File file) {
        this.file = file;
        try {
            if (file.exists()) {
                JSONObject o = new JSONObject(new String(Library.readFile(file), "UTF-8"));
                Iterator<String> it = o.keys();
                while (it.hasNext()) { String k = it.next(); map.put(k, o.get(k)); }
            }
        } catch (Exception ignored) { }
    }

    public synchronized String getString(String k, String d) { Object v = map.get(k); return v == null ? d : String.valueOf(v); }
    public synchronized boolean getBoolean(String k, boolean d) { Object v = map.get(k); return v instanceof Boolean ? (Boolean) v : d; }
    public synchronized int getInt(String k, int d) { Object v = map.get(k); return v instanceof Number ? ((Number) v).intValue() : d; }
    public synchronized long getLong(String k, long d) { Object v = map.get(k); return v instanceof Number ? ((Number) v).longValue() : d; }
    public synchronized float getFloat(String k, float d) { Object v = map.get(k); return v instanceof Number ? ((Number) v).floatValue() : d; }
    public synchronized boolean contains(String k) { return map.containsKey(k); }
    public synchronized Map<String, ?> getAll() { return new HashMap<>(map); }

    public Editor edit() {
        return new Editor() {
            final Map<String, Object> put = new LinkedHashMap<>();
            final java.util.Set<String> del = new java.util.HashSet<>();
            boolean clear;
            public Editor putString(String k, String v) { put.put(k, v); return this; }
            public Editor putBoolean(String k, boolean v) { put.put(k, v); return this; }
            public Editor putInt(String k, int v) { put.put(k, v); return this; }
            public Editor putLong(String k, long v) { put.put(k, v); return this; }
            public Editor putFloat(String k, float v) { put.put(k, (double) v); return this; }
            public Editor remove(String k) { del.add(k); return this; }
            public Editor clear() { clear = true; return this; }
            public void apply() { commit(); }
            public boolean commit() {
                synchronized (FileKV.this) {
                    if (clear) map.clear();
                    for (String k : del) map.remove(k);
                    map.putAll(put);
                    return save();
                }
            }
        };
    }

    boolean save() {
        try {
            File dir = file.getAbsoluteFile().getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try { o.write(new JSONObject(map).toString().getBytes("UTF-8")); o.getFD().sync(); } finally { o.close(); }
            if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) return false; }
            return true;
        } catch (Exception e) { return false; }
    }
}
