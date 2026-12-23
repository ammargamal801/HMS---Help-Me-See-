package org.hms.prototype;

import android.graphics.Bitmap;

/** Where an external source delivers frames. Each sink belongs to ONE description session. */
interface FrameSink {
    /** False while the detector is busy or after the session ended; do not fetch a frame then. */
    boolean isReady();

    /**
     * Takes ownership of the bitmap: it is recycled if dropped or stale, otherwise passed to the
     * session callback for the preview. The caller must not use it again. Nothing is queued.
     */
    boolean onImageReceived(Bitmap bitmap, FrameTiming timing);
}
