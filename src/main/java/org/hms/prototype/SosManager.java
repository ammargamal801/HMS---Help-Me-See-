package org.hms.prototype;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.location.CurrentLocationRequest;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Map;

/**
 * The one and only SOS logic. The Home SOS button AND the voice command call the same method:
 *
 *     SosManager.sendSos(context, callback);      // callback may be null
 *
 * It gets a real current location, writes alerts/{newId} = { userUid, lat, lng, time },
 * and speaks "Help request sent" ONLY after Firestore confirmed the write.
 * Call it on the main thread. It needs the location permission (UserLocationSharer asks for it).
 */
public final class SosManager {
    public static final String SUCCESS_MESSAGE = "Help request sent";

    public interface Callback {
        /** Firestore confirmed the alert. "Help request sent" was already spoken. */
        void onSuccess();

        /** Nothing was sent. reason is short and readable. It was already spoken. */
        void onFailure(String reason);

        /** No server answer yet (offline). The alert stays queued and is sent when online. */
        default void onWaitingForConnection() {}
    }

    private static final long LOCATION_TIMEOUT_MS = 10_000L;
    private static final long LOCATION_MAX_AGE_MS = 60_000L;
    private static final long WRITE_SLOW_MS = 15_000L;

    private static boolean busy; // main thread only
    private static final String TAG = "HMS SOS";
    private static long started;

    private SosManager() {}

    public static void sendSos(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        Speaker.init(app);

        if (busy) {
            if (callback != null) callback.onFailure("A help request is already being sent.");
            return;
        }
        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            fail("You are not signed in.", callback);
            return;
        }
        if (!LocationTracker.hasPermission(app)) {
            fail("Location permission is not granted.", callback);
            return;
        }
        busy = true;
        Speaker.say("Sending help request");
        started = android.os.SystemClock.elapsedRealtime();
        android.util.Log.i(TAG, "SOS pressed");
        getLocation(app, me.getUid(), callback);
    }

    @SuppressLint("MissingPermission") // sendSos() checked the permission just before
    private static void getLocation(Context app, String uid, Callback callback) {
        FusedLocationProviderClient client = LocationServices.getFusedLocationProviderClient(app);
        CurrentLocationRequest request = new CurrentLocationRequest.Builder()
                .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                .setDurationMillis(LOCATION_TIMEOUT_MS)
                .setMaxUpdateAgeMillis(LOCATION_MAX_AGE_MS)
                .build();
        try {
            client.getCurrentLocation(request, new CancellationTokenSource().getToken())
                    .addOnSuccessListener(location -> {
                        android.util.Log.i(TAG, "location after " + (android.os.SystemClock.elapsedRealtime() - started) + " ms");
                        if (location == null || !valid(location)) {
                            busy = false;
                            fail("Could not get your location. Turn on Location and try again.",
                                    callback);
                            return;
                        }
                        writeAlert(uid, location.getLatitude(), location.getLongitude(), callback);
                    })
                    .addOnFailureListener(error -> {
                        busy = false;
                        fail("Could not get your location.", callback);
                    });
        } catch (SecurityException error) {
            busy = false;
            fail("Location permission is not granted.", callback);
        }
    }

    private static void writeAlert(String uid, double lat, double lng, Callback callback) {
        Map<String, Object> data = new HashMap<>();
        data.put(FirestorePaths.F_USER_UID, uid);
        data.put(FirestorePaths.F_LAT, lat);
        data.put(FirestorePaths.F_LNG, lng);
        data.put(FirestorePaths.F_TIME, FieldValue.serverTimestamp());

        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] finished = {false};
        Runnable slow = () -> {
            if (finished[0]) return;
            busy = false; // allow another try; a second queued alert is better than none
            Speaker.say("No connection. Your help request is waiting to be sent.");
            if (callback != null) callback.onWaitingForConnection();
        };
        handler.postDelayed(slow, WRITE_SLOW_MS);

        FirebaseFirestore.getInstance().collection(FirestorePaths.ALERTS).add(data)
                .addOnSuccessListener(ref -> {
                    android.util.Log.i(TAG, "saved after " + (android.os.SystemClock.elapsedRealtime() - started) + " ms");
                    finished[0] = true;
                    handler.removeCallbacks(slow);
                    busy = false;
                    Speaker.say(SUCCESS_MESSAGE);
                    if (callback != null) callback.onSuccess();
                })
                .addOnFailureListener(error -> {
                    android.util.Log.w(TAG, "save failed after " + (android.os.SystemClock.elapsedRealtime() - started) + " ms", error);
                    finished[0] = true;
                    handler.removeCallbacks(slow);
                    busy = false;
                    fail(FirestoreErrors.isPermissionDenied(error)
                            ? "Not allowed. Make sure you are signed in with a user account."
                            : FirestoreErrors.describe(error), callback);
                });
    }

    private static boolean valid(Location location) {
        double lat = location.getLatitude();
        double lng = location.getLongitude();
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180;
    }

    private static void fail(String reason, Callback callback) {
        Speaker.say("Help request failed. " + reason);
        if (callback != null) callback.onFailure(reason);
    }
}
