
package org.hms.prototype;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

import com.google.android.gms.location.CurrentLocationRequest;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

/**
 * The one and only SOS logic. The Home SOS button AND the voice command call the same method:
 *
 * SosManager.sendSos(context, callback);
 *
 * It uses the freshest location available (tracker cache, then Android's last known
 * location, both at most 60 seconds old), and falls back to a new current location
 * request only if neither is available. Then it writes alerts/{newId} = { userUid, lat, lng, time },
 * and speaks "Help request sent" ONLY after Firestore confirmed the write.
 */
public final class SosManager {

    public static final String SUCCESS_MESSAGE = "Help request sent";

    public interface Callback {
        void onSuccess();

        void onFailure(String reason);

        default void onWaitingForConnection() {}
    }

    private static final long LOCATION_TIMEOUT_MS = 10_000L;
    private static final long LOCATION_MAX_AGE_MS = 60_000L;
    private static final long WRITE_SLOW_MS = 15_000L;

    private static Request active;
    static final String TAG = "HMS SOS";

    private static final class Request {
        final long started = SystemClock.elapsedRealtime();
        final Callback callback;
        final WeakReference<View> senderView;

        Request(Context context, Callback callback) {
            this.callback = callback;
            senderView = new WeakReference<>(
                    context instanceof Activity
                            ? ((Activity) context).getWindow().getDecorView()
                            : null
            );
        }

        void log(String stage) {
            Log.i(TAG, stage + " at "
                    + (SystemClock.elapsedRealtime() - started) + " ms");
        }

        void release() {
            if (active == this) active = null;
        }
    }

    private SosManager() {}

    public static void sendSos(Context context, Callback callback) {
        Request attempt = new Request(context, callback);
        attempt.log("trigger pressed or spoken");

        Context app = context.getApplicationContext();
        Speaker.init(app);

        if (active != null) {
            Speaker.say("A help request is already being sent.");
            if (callback != null) {
                callback.onFailure("A help request is already being sent.");
            }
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

        active = attempt;

        Speaker.say("Sending help request",
                () -> attempt.log("sending speech started"));

        getLocation(app, me.getUid(), attempt);
    }

    @SuppressLint("MissingPermission")
    private static void getLocation(
            Context app,
            String uid,
            Request attempt
    ) {
        FusedLocationProviderClient client =
                LocationServices.getFusedLocationProviderClient(app);

        Location cached = LocationTracker.getLatestLocation();

        if (cached != null && valid(cached)) {
            attempt.log("cached location used");

            writeAlert(
                    uid,
                    cached.getLatitude(),
                    cached.getLongitude(),
                    attempt
            );
            return;
        }

        client.getLastLocation()
                .addOnSuccessListener(last -> {
                    long age = last == null
                            ? -1
                            : System.currentTimeMillis() - last.getTime();

                    if (last != null
                            && valid(last)
                            && age >= 0
                            && age <= LOCATION_MAX_AGE_MS) {

                        attempt.log("last known location used");

                        writeAlert(
                                uid,
                                last.getLatitude(),
                                last.getLongitude(),
                                attempt
                        );

                    } else {
                        requestCurrentLocation(client, uid, attempt);
                    }
                })
                .addOnFailureListener(error ->
                        requestCurrentLocation(client, uid, attempt)
                );
    }

    @SuppressLint("MissingPermission")
    private static void requestCurrentLocation(
            FusedLocationProviderClient client,
            String uid,
            Request attempt
    ) {
        Callback callback = attempt.callback;

        CurrentLocationRequest request =
                new CurrentLocationRequest.Builder()
                        .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                        .setDurationMillis(LOCATION_TIMEOUT_MS)
                        .setMaxUpdateAgeMillis(LOCATION_MAX_AGE_MS)
                        .build();

        try {
            attempt.log("location requested");

            client.getCurrentLocation(
                    request,
                    new CancellationTokenSource().getToken()
            ).addOnSuccessListener(location -> {
                attempt.log("location returned");

                if (location == null || !valid(location)) {
                    attempt.release();
                    fail(
                            "Could not get your location. Turn on Location and try again.",
                            callback
                    );
                    return;
                }

                writeAlert(
                        uid,
                        location.getLatitude(),
                        location.getLongitude(),
                        attempt
                );

            }).addOnFailureListener(error -> {
                attempt.release();
                fail("Could not get your location.", callback);
            });

        } catch (SecurityException error) {
            attempt.release();
            fail("Location permission is not granted.", callback);
        }
    }

    private static void writeAlert(
            String uid,
            double lat,
            double lng,
            Request attempt
    ) {
        Callback callback = attempt.callback;

        Map<String, Object> data = new HashMap<>();
        data.put(FirestorePaths.F_USER_UID, uid);
        data.put(FirestorePaths.F_LAT, lat);
        data.put(FirestorePaths.F_LNG, lng);
        data.put(FirestorePaths.F_TIME, FieldValue.serverTimestamp());

        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] finished = {false};

        Runnable slow = () -> {
            if (finished[0]) return;

            attempt.release();
            Speaker.say(
                    "No connection. Your help request is waiting to be sent."
            );

            if (callback != null) {
                callback.onWaitingForConnection();
            }
        };

        handler.postDelayed(slow, WRITE_SLOW_MS);

        attempt.log("write submitted to Firestore SDK");

        FirebaseFirestore.getInstance()
                .collection(FirestorePaths.ALERTS)
                .add(data)
                .addOnSuccessListener(ref -> {
                    attempt.log("write confirmed");

                    finished[0] = true;
                    handler.removeCallbacks(slow);
                    attempt.release();

                    View sender = attempt.senderView.get();

                    if (sender != null && sender.isAttachedToWindow()) {
                        UiKit.feedback(sender);
                    }

                    Speaker.say(
                            SUCCESS_MESSAGE,
                            () -> attempt.log("confirmation speech started")
                    );

                    if (callback != null) {
                        callback.onSuccess();
                    }
                })
                .addOnFailureListener(error -> {
                    attempt.log("write failed");

                    finished[0] = true;
                    handler.removeCallbacks(slow);
                    attempt.release();

                    fail(
                            FirestoreErrors.isPermissionDenied(error)
                                    ? "Not allowed. Make sure you are signed in with a user account."
                                    : FirestoreErrors.describe(error),
                            callback
                    );
                });
    }

    private static boolean valid(Location location) {
        double lat = location.getLatitude();
        double lng = location.getLongitude();

        return !Double.isNaN(lat)
                && !Double.isNaN(lng)
                && lat >= -90 && lat <= 90
                && lng >= -180 && lng <= 180;
    }

    private static void fail(String reason, Callback callback) {
        Speaker.say("Help request failed. " + reason);

        if (callback != null) {
            callback.onFailure(reason);
        }
    }
}
