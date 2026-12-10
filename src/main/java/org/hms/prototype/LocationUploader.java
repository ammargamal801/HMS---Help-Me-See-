package org.hms.prototype;

/**
 * Integration point for Phase 2. Nothing implements this yet.
 *
 * Later, one small class will implement upload() and write one document to
 * users/{uid}/locations with the fields lat, lng and time. Where the uid comes
 * from depends on the Accounts team (Task 1B), so it is NOT decided here.
 *
 * LocationTracker calls upload() after every new location, but only if an
 * uploader was set with LocationTracker.setUploader().
 */
public interface LocationUploader {
    /** timeMillis is the time of the location fix, in milliseconds since 1970. */
    void upload(double lat, double lng, long timeMillis);
}
