package org.hms.prototype;

/**
 * Receives every FRESH location from LocationTracker (see FirestoreLocationUploader).
 * Plug it in with LocationTracker.setUploader().
 */
public interface LocationUploader {
    /** timeMillis is the time of the location fix, in milliseconds since 1970. */
    void upload(double lat, double lng, long timeMillis);
}
