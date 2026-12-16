package org.hms.prototype;

import android.graphics.Bitmap;

/**
 * Where an external image source delivers its frames. Each sink belongs to ONE description session.
 * After that session ends, the sink ignores everything, so a late HTTP response cannot reach a
 * newer session.
 */
interface FrameSink {
    /**
     * Safe to call from any thread; a background thread is recommended because the image is copied.
     *
     * The caller keeps ownership of the bitmap. It is copied before this method returns, and is
     * never modified or recycled here. Do not recycle or modify it while this call is running.
     *
     * @return true if the frame was accepted; false if it was dropped (session ended, detector
     *         busy, too soon after the previous frame, or invalid bitmap). Dropped frames are not
     *         queued, so just send the next one.
     */
    boolean onImageReceived(Bitmap bitmap);
}