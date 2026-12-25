/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.concurrent.Executor;

/**
 * Keeps a 3D picture moving under the finger when drawing it takes longer than the time between two touches: one picture
 * is drawn at a time, every finished one is shown, and the next starts from where the finger is by then. (Throwing away
 * a picture because a newer touch had arrived left the view frozen until the finger stopped.)
 *
 * request(), and the work and show steps' bookkeeping, happen on the UI thread; draw() on the worker.
 */
abstract class LiveRender<J, P> {
    final Executor worker;
    private boolean busy, want, wantFast, runningFast;
    private volatile boolean cancel;

    LiveRender(Executor worker) { this.worker = worker; }

    /** UI thread: everything the worker needs for a picture of the view as it is now, or null to draw nothing. */
    abstract J prepare(boolean fast);
    /** Worker: draws it, or returns null if stop() became true. */
    abstract P draw(J job) throws Exception;
    /** UI thread: a finished picture. */
    abstract void show(J job, P picture);
    /** Runs r on the UI thread. */
    abstract void ui(Runnable r);

    /** For draw(): a sharp picture isn't wanted any more because the view moved. */
    final boolean stopped() { return cancel; }

    final boolean busy() { return busy; }

    /** Asks for a picture of the current view: a fast one while dragging, else a sharp one. UI thread. */
    final void request(boolean fast) {
        want = true;
        wantFast = fast;
        if (!busy) next();
        else if (!runningFast) cancel = true;   // a sharp picture of a view that has already changed
    }

    private void next() {
        want = false;
        final J job = prepare(wantFast);
        if (job == null) return;
        busy = true;
        runningFast = wantFast;
        cancel = false;
        try {
            worker.execute(new Runnable() {
                public void run() {
                    P p = null;
                    try { p = draw(job); } catch (Throwable ignored) { }
                    final P done = p;
                    final boolean stop = cancel;
                    ui(new Runnable() {
                        public void run() {
                            busy = false;
                            if (done != null && !stop) show(job, done);
                            if (want) next();
                        }
                    });
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closing) { busy = false; }
    }
}
