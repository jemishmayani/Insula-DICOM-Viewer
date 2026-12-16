/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Receives the browser's return from the hospital sign-in page (com.insula.dicomviewer:/oauth2redirect?code=…&state=…),
 * hands it to the waiting sign-in, and brings the PACS screen back. The answer is only used if its state matches the
 * sign-in this app started (OAuth.finish), so another app opening this address can't sign the user in to anything.
 */
public class OAuthRedirectActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getIntent() != null && getIntent().getData() != null) OAuth.deliver(getIntent().getData().toString());
        Intent i = new Intent(this, PacsActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }
}
