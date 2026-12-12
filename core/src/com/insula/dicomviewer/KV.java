/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.Map;

/** Key-value settings, with the same method names as Android's SharedPreferences so shared code reads naturally. */
public interface KV {
    String getString(String key, String def);
    boolean getBoolean(String key, boolean def);
    int getInt(String key, int def);
    long getLong(String key, long def);
    float getFloat(String key, float def);
    boolean contains(String key);
    Map<String, ?> getAll();
    Editor edit();

    interface Editor {
        Editor putString(String key, String v);
        Editor putBoolean(String key, boolean v);
        Editor putInt(String key, int v);
        Editor putLong(String key, long v);
        Editor putFloat(String key, float v);
        Editor remove(String key);
        Editor clear();
        void apply();
        boolean commit();
    }
}
