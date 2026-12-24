package org.hms.prototype;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Looper;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationAvailability;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

/**
 * Reusable location source built on the Fused Location Provider.
 *
 * Usage from any screen:
 *   tracker = new LocationTracker(this, LocationTracker.DEFAULT_INTERVAL_MS, listener);
 *   onResume(): tracker.start();     onPause(): tracker.stop();
 *
 * This class does NOT ask for permission (only an Activity can). Check
 * LocationTracker.hasPermission(context) first. All callbacks run on the main thread.
 */
public final class LocationTracker {
    /** One update every 30 seconds, as required by Task 2B. */
    public static final long DEFAULT_INTERVAL_MS = 30_000L;

    /** A fix older than this is shown on screen but never handed to the uploader. */
    private static final long MAX_UPLOAD_AGE_MS = 60_000L;

    /** Receives results. Both methods are called on the main thread. */
    public interface Listener {
        /** timeMillis is the time of the location fix (milliseconds since 1970). */
        void onLocation(double lat, double lng, long timeMillis);

        /** Permission missing, Location switched off, or the update request failed. */
        void onUnavailable(String reason);
    }

    private final Context context;
    private final FusedLocationProviderClient client;
    private final long intervalMs;
    private final Listener listener;
    private LocationUploader uploader;
    private boolean running;
    private long lastDeliveredTime;
    // static so SosManager can read the latest fix without holding a tracker instance.
    // Safe here because only one tracker runs (inside UserLocationSharer).
    private static volatile Location latestLocation;

    /** Latest fix, or null if there is none or it is older than MAX_UPLOAD_AGE_MS. */
    public static Location getLatestLocation() {
        Location location = latestLocation;

        if (location == null) return null;

        long age = System.currentTimeMillis() - location.getTime();

        if (age < 0 || age > MAX_UPLOAD_AGE_MS) return null;

        return new Location(location);
    }

    private final LocationCallback callback = new LocationCallback() {
        @Override
        public void onLocationResult(LocationResult result) {
            Location latest = result.getLastLocation();
            if (latest != null) deliver(latest);
        }

        @Override
        public void onLocationAvailability(LocationAvailability availability) {
            if (!availability.isLocationAvailable()) {
                listener.onUnavailable("Location is turned off or not available. "
                        + "Turn on Location in the phone settings.");
            }
        }
    };

    public LocationTracker(Context context, long intervalMs, Listener listener) {
        this.context = context.getApplicationContext();
        this.client = LocationServices.getFusedLocationProviderClient(this.context);
        this.intervalMs = intervalMs;
        this.listener = listener;
    }

    /** True if the user allowed precise or approximate location. */
    public static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Optional. Set this later when the Firestore write exists. Pass null to remove. */
    public void setUploader(LocationUploader uploader) {
        this.uploader = uploader;
    }

    public boolean isRunning() {
        return running;
    }

    /** Starts the 30 second updates. Safe to call again while already running. */
    @SuppressLint("MissingPermission") // hasPermission() is checked on the first lines below
    public boolean start() {
        if (running) return true;
        if (!hasPermission(context)) {
            listener.onUnavailable("Location permission is not granted.");
            return false;
        }
        LocationRequest request = new LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
                .setMinUpdateIntervalMillis(intervalMs)
                .setWaitForAccurateLocation(false)
                .build();
        running = true;

        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
                    .addOnFailureListener(error -> listener.onUnavailable(
                            "Could not start location updates: " + error.getMessage()));
            // Show something right away instead of waiting up to 30 seconds.
            client.getLastLocation().addOnSuccessListener(location -> {
                if (running && location != null) deliver(location);
            });
        } catch (SecurityException error) {
            running = false;
            listener.onUnavailable("Location permission is not granted.");
            return false;
        }
        return true;
    }

    /** Stops the updates. Call this in onPause() so nothing runs in the background. */
    public void stop() {
        if (!running) return;
        running = false;
        client.removeLocationUpdates(callback);
        lastDeliveredTime = 0;
    }

    private void deliver(Location location) {
        long time = location.getTime();
        if (time < lastDeliveredTime) return; // ignore an older fix that arrives late
        lastDeliveredTime = time;
        latestLocation = new Location(location);
        listener.onLocation(location.getLatitude(), location.getLongitude(), time);
        // Never upload an old cached position as if it were current.
        boolean fresh = System.currentTimeMillis() - time <= MAX_UPLOAD_AGE_MS;
        if (uploader != null && fresh) {
            uploader.upload(location.getLatitude(), location.getLongitude(), time);
        }
    }
}
