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

    // ---------------- DICOM video with the phone's own decoders (MediaCodec) ----------------
    @Override public String videoHelp() { return "This phone's video decoder couldn't play it. Open it in Insula on a computer (with ffmpeg), or export it from the sending system as images."; }

    /**
     * Decodes an MPEG-2, H.264, or HEVC elementary stream with MediaCodec: the stream is cut into access units
     * (pictures), parameter sets go first as codec configuration, and each decoded picture is read as YUV 4:2:0
     * (any layout, through Image planes) and turned into RGB. Returns null if the phone has no decoder for it.
     */
    @Override public int[][] decodeVideo(byte[] stream, String format, int w, int h, int maxFrames) throws Exception {
        String mime = format.equals("h264") ? "video/avc" : format.equals("hevc") ? "video/hevc" : "video/mpeg2";
        java.util.List<byte[]> units = VideoUnits.split(stream, format);
        if (units.isEmpty()) return null;
        // Every decoder the phone has for this format: software ones first (they accept any picture size; hardware
        // decoders often refuse small or unusual sizes), then hardware.
        java.util.List<String> names = new java.util.ArrayList<>();
        for (android.media.MediaCodecInfo ci : new android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (ci.isEncoder()) continue;
            for (String t : ci.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) {
                String n = ci.getName();
                boolean sw = n.startsWith("c2.android.") || n.startsWith("OMX.google.") || n.toLowerCase(java.util.Locale.ROOT).contains(".sw.");
                if (sw) names.add(0, n); else names.add(n);
            }
        }
        if (names.isEmpty()) return null;
        Exception last = null;
        for (String n : names) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try { return decodeWith(n, mime, units, format, w, h, maxFrames, attempt == 0); }
                catch (Exception e) { last = e; }
            }
        }
        throw new Exception("The phone's video decoders couldn't play this video (" + (last == null ? "no decoder" : last.getClass().getSimpleName() + (last.getMessage() == null ? "" : ": " + last.getMessage())) + "). Open it in Insula on a computer, or export it as images.");
    }

    int[][] decodeWith(String name, String mime, java.util.List<byte[]> units, String format, int w, int h, int maxFrames, boolean flexible) throws Exception {
        android.media.MediaCodec codec = android.media.MediaCodec.createByCodecName(name);
        java.util.List<int[]> frames = new java.util.ArrayList<>();
        try {
            android.media.MediaFormat mf = android.media.MediaFormat.createVideoFormat(mime, w, h);
            if (flexible) mf.setInteger(android.media.MediaFormat.KEY_COLOR_FORMAT, 0x7F420888);   // COLOR_FormatYUV420Flexible
            codec.configure(mf, null, null, 0);
            codec.start();
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            int next = 0;
            boolean inputDone = false;
            long deadline = System.currentTimeMillis() + 60000;
            while (frames.size() < maxFrames && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        java.nio.ByteBuffer buf = codec.getInputBuffer(in);
                        if (next >= units.size()) { codec.queueInputBuffer(in, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true; }
                        else {
                            byte[] u = units.get(next);
                            int n = Math.min(u.length, buf.capacity());
                            buf.clear();
                            buf.put(u, 0, n);
                            boolean config = VideoUnits.isConfig(u, format);
                            codec.queueInputBuffer(in, 0, n, next * 40000L, config ? android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG : 0);
                            next++;
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10000);
                if (out >= 0) {
                    if (info.size > 0) {
                        android.media.Image img = codec.getOutputImage(out);
                        if (img != null) { frames.add(toArgb(img, w, h)); img.close(); }
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) { }
            codec.release();
        }
        if (frames.isEmpty()) throw new Exception(name + " returned no pictures");
        return frames.toArray(new int[0][]);
    }

    /** YUV 4:2:0 (any plane layout) to ARGB, BT.601 limited range, cropped or padded to w × h. */
    static int[] toArgb(android.media.Image img, int w, int h) {
        android.media.Image.Plane[] p = img.getPlanes();
        java.nio.ByteBuffer Y = p[0].getBuffer(), U = p[1].getBuffer(), V = p[2].getBuffer();
        int ys = p[0].getRowStride(), yp = p[0].getPixelStride(), us = p[1].getRowStride(), up = p[1].getPixelStride(), vs = p[2].getRowStride(), vp = p[2].getPixelStride();
        android.graphics.Rect crop = img.getCropRect();
        int ox = crop == null ? 0 : crop.left, oy = crop == null ? 0 : crop.top;
        int iw = Math.min(w, img.getWidth() - ox), ih = Math.min(h, img.getHeight() - oy);
        int[] out = new int[w * h];
        for (int y = 0; y < ih; y++) {
            int sy = y + oy;
            for (int x = 0; x < iw; x++) {
                int sx = x + ox;
                int yy = (Y.get(sy * ys + sx * yp) & 255) - 16;
                int uu = (U.get((sy / 2) * us + (sx / 2) * up) & 255) - 128, vv = (V.get((sy / 2) * vs + (sx / 2) * vp) & 255) - 128;
                int c = 298 * Math.max(0, yy);
                int r = (c + 409 * vv + 128) >> 8, g = (c - 100 * uu - 208 * vv + 128) >> 8, b = (c + 516 * uu + 128) >> 8;
                out[y * w + x] = 0xFF000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
            }
        }
        return out;
    }

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }
}
