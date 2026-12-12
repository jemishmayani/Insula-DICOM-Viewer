/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.util.Map;

/** The Android implementation of the platform services used by the shared core. */
final class AndroidPlatform extends Platform {
    final Context c;

    AndroidPlatform(Context c) { this.c = c.getApplicationContext(); }

    public KV prefs(String name) {
        final SharedPreferences sp = c.getSharedPreferences(name, Context.MODE_PRIVATE);
        return new KV() {
            public String getString(String k, String d) { return sp.getString(k, d); }
            public boolean getBoolean(String k, boolean d) { return sp.getBoolean(k, d); }
            public int getInt(String k, int d) { return sp.getInt(k, d); }
            public long getLong(String k, long d) { return sp.getLong(k, d); }
            public float getFloat(String k, float d) { return sp.getFloat(k, d); }
            public boolean contains(String k) { return sp.contains(k); }
            public Map<String, ?> getAll() { return sp.getAll(); }
            public Editor edit() {
                final SharedPreferences.Editor e = sp.edit();
                return new Editor() {
                    public Editor putString(String k, String v) { e.putString(k, v); return this; }
                    public Editor putBoolean(String k, boolean v) { e.putBoolean(k, v); return this; }
                    public Editor putInt(String k, int v) { e.putInt(k, v); return this; }
                    public Editor putLong(String k, long v) { e.putLong(k, v); return this; }
                    public Editor putFloat(String k, float v) { e.putFloat(k, v); return this; }
                    public Editor remove(String k) { e.remove(k); return this; }
                    public Editor clear() { e.clear(); return this; }
                    public void apply() { e.apply(); }
                    public boolean commit() { return e.commit(); }
                };
            }
        };
    }

    public int[] decodeJpeg(byte[] data, int[] wh) {
        Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bm == null) return null;
        wh[0] = bm.getWidth(); wh[1] = bm.getHeight();
        int[] px = new int[wh[0] * wh[1]];
        bm.getPixels(px, 0, wh[0], 0, 0, wh[0], wh[1]);
        bm.recycle();
        return px;
    }

    public String encrypt(String plain) { return Vault.enc(plain); }
    public String decrypt(String stored) { return Vault.dec(stored); }

    public Object makeImage(int[] argb, int w, int h) { return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888); }
}
