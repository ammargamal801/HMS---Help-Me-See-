package org.hms.prototype;

/**
 * An image source other than the phone camera (for example the ESP32 camera).
 * MainActivity calls both methods on the UI thread, so they must return quickly and do all
 * network work on a background thread.
 */
interface ImageSource {
    /** Begin delivering frames to this sink. */
    void start(FrameSink sink);

    /** Stop requesting and delivering frames. */
    void stop();
}
