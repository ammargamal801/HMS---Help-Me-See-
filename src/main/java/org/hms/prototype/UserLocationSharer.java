package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;

import java.lang.ref.WeakReference;

/**
 * Uploads the USER's location every 30 seconds while the app is open
 * (any screen of the app is visible). No background location is used.
 *
 * How to connect it: call UserLocationSharer.install(this) once in HomeActivity.onCreate().
 * After that it follows the app by itself: it starts when a screen becomes visible, keeps
 * running while the user moves between Home and the camera screen, and stops when the app
 * leaves the screen. It does nothing unless a signed-in account has role "user".
 */
public final class UserLocationSharer implements Application.ActivityLifecycleCallbacks {
    private static final String TAG = "HMS-Location";
    private static final int REQUEST_LOCATION = 3001;
    private static final long UNAVAILABLE_GRACE_MS = 20_000L;

    private static UserLocationSharer instance;

    /** Call once from HomeActivity.onCreate(). Calling it again does nothing. */
    public static synchronized void install(Activity homeScreen) {
        if (instance != null) return;
        instance = new UserLocationSharer(homeScreen);
        homeScreen.getApplication().registerActivityLifecycleCallbacks(instance);
    }

    private final Application app;
    private final Class<? extends Activity> permissionScreen;
    private final LocationTracker tracker;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private WeakReference<Activity> resumed = new WeakReference<>(null);
    private int startedScreens;
    private boolean askedForPermission;
    private boolean announcedDenied;
    private boolean announcedUnavailable;
    private boolean gotLocation;

    private String verifiedUid;
    private boolean verifiedIsUser;
    private boolean verifying;

    private final Runnable unavailableCheck = new Runnable() {
        @Override
        public void run() {
            if (tracker.isRunning() && !gotLocation && !announcedUnavailable) {
                announcedUnavailable = true;
                Speaker.say("Location is not available. Your caregiver cannot see where you are.");
            }
        }
    };

    private UserLocationSharer(Activity homeScreen) {
        this.app = homeScreen.getApplication();
        this.permissionScreen = homeScreen.getClass();
        Speaker.init(app);
        this.tracker = new LocationTracker(app, LocationTracker.DEFAULT_INTERVAL_MS,
                new LocationTracker.Listener() {
                    @Override
                    public void onLocation(double lat, double lng, long timeMillis) {
                        gotLocation = true;
                        announcedUnavailable = false;
                        handler.removeCallbacks(unavailableCheck);
                    }

                    @Override
                    public void onUnavailable(String reason) {
                        Log.w(TAG, reason);
                        // The first report is often a false alarm before the first fix,
                        // so only speak if there is still no location after a while.
                        handler.removeCallbacks(unavailableCheck);
                        handler.postDelayed(unavailableCheck, UNAVAILABLE_GRACE_MS);
                    }
                });
        this.tracker.setUploader(new FirestoreLocationUploader());
    }

    // -------------------------------------------------------------- lifecycle callbacks

    @Override
    public void onActivityStarted(Activity activity) {
        startedScreens++;
    }

    @Override
    public void onActivityResumed(Activity activity) {
        resumed = new WeakReference<>(activity);
        evaluate(activity);
    }

    @Override
    public void onActivityStopped(Activity activity) {
        startedScreens = Math.max(0, startedScreens - 1);
        if (startedScreens == 0) {
            tracker.stop(); // the app is no longer on screen
            handler.removeCallbacks(unavailableCheck);
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
    @Override public void onActivityDestroyed(Activity activity) {}

    // ---------------------------------------------------------------------------- logic

    private void evaluate(Activity current) {
        if (startedScreens <= 0) return;

        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            tracker.stop();
            return;
        }
        if (!me.getUid().equals(verifiedUid)) {
            verifyRole(me.getUid());
            return;
        }
        if (!verifiedIsUser) {
            tracker.stop(); // caregiver accounts never share their location
            return;
        }
        if (LocationTracker.hasPermission(app)) {
            if (!tracker.isRunning()) gotLocation = false;
            tracker.start();
            return;
        }
        // No permission. Ask once, and only from the Home screen, so it cannot collide
        // with the camera screen's own permission request.
        if (current != null && current.getClass() == permissionScreen) {
            if (!askedForPermission) {
                askedForPermission = true;
                Speaker.say("Allow location access to share your location with your caregiver or send an S O S.");
                current.requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION);
            } else if (!announcedDenied) {
                announcedDenied = true;
                Speaker.say("Location permission is off. Your caregiver cannot see where you are.");
            }
        }
    }

    /** Reads users/{uid}.role once per account, so caregivers never upload a location. */
    private void verifyRole(String uid) {
        if (verifying) return;
        verifying = true;
        FirebaseFirestore.getInstance().collection(FirestorePaths.USERS).document(uid).get()
                .addOnSuccessListener(doc -> {
                    verifying = false;
                    verifiedUid = uid;
                    verifiedIsUser = FirestorePaths.ROLE_USER.equals(
                            doc.getString(FirestorePaths.F_ROLE));
                    evaluate(resumed.get());
                })
                .addOnFailureListener(error -> {
                    verifying = false;
                    Log.w(TAG, "Could not read the account role: "
                            + FirestoreErrors.describe(error));
                });
    }
}
