package org.hms.prototype;

/** SystemClock.elapsedRealtime() marks for one device frame. */
final class FrameTiming {
    final long requestStart;
    long responseDone;
    long decodeDone;
    long inferenceStart;
    long inferenceDone;

    FrameTiming(long requestStart) {
        this.requestStart = requestStart;
    }
}
