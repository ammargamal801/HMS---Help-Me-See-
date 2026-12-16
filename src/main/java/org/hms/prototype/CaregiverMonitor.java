package org.hms.prototype;

import android.util.Log;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.MetadataChanges;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Watches ONE linked user for the caregiver: the user's name, the latest location
 * (locations/{userUid}) and SOS alerts (alerts where userUid == linked uid).
 *
 * start() always calls stop() first, so listeners can never be duplicated.
 * Always call stop() when the screen is destroyed. All callbacks run on the main thread.
 */
public final class CaregiverMonitor {

    /** One SOS alert. lat/lng are null if the stored values are missing or invalid. */
    public static final class Alert {
        public final String id;
        public final Double lat;
        public final Double lng;
        public final Date time; // can be null

        Alert(String id, Double lat, Double lng, Date time) {
            this.id = id;
            this.lat = lat;
            this.lng = lng;
            this.time = time;
        }

        public boolean hasLocation() {
            return lat != null && lng != null;
        }
    }

    public interface Listener {
        void onUserName(String name);
        void onLocation(double lat, double lng, Date time);
        /** No location yet, invalid data, or a listener error. */
        void onLocationProblem(String message);
        /** The newest alert, or null when there are none. */
        void onLatestAlert(Alert alert);
        /** An alert that arrived after the listener was running. Show a notification here. */
        void onNewAlert(Alert alert);
        void onAlertsError(String message);
    }

    // Remembered while the process lives, so recreating the screen (rotation) neither
    // repeats old notifications nor misses an alert that arrived in between.
    private static String seenForUid;
    private static final Set<String> seenAlertIds = new HashSet<>();
    private static boolean seeded;

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private ListenerRegistration locationRegistration;
    private ListenerRegistration alertsRegistration;
    private int generation;

    public void start(String userUid, Listener listener) {
        stop();
        final int gen = generation;

        if (!userUid.equals(seenForUid)) {
            seenForUid = userUid;
            seenAlertIds.clear();
            seeded = false;
        }

        db.collection(FirestorePaths.USERS).document(userUid).get()
                .addOnSuccessListener(doc -> {
                    if (gen != generation) return;
                    String name = doc.getString(FirestorePaths.F_NAME);
                    listener.onUserName(name == null || name.isEmpty() ? "Linked user" : name);
                })
                .addOnFailureListener(error -> {
                    if (gen != generation) return;
                    listener.onUserName("Linked user");
                });

        locationRegistration = db.collection(FirestorePaths.LOCATIONS).document(userUid)
                .addSnapshotListener((snapshot, error) -> {
                    if (gen != generation) return;
                    if (error != null) {
                        listener.onLocationProblem(
                                "Could not load the location: " + FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null || !snapshot.exists()) {
                        listener.onLocationProblem("No location received from this person yet.");
                        return;
                    }
                    Double lat = asNumber(snapshot.get(FirestorePaths.F_LAT));
                    Double lng = asNumber(snapshot.get(FirestorePaths.F_LNG));
                    Timestamp time = snapshot.getTimestamp(FirestorePaths.F_TIME,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                    if (!validCoordinates(lat, lng) || time == null) {
                        listener.onLocationProblem("The stored location data is invalid.");
                        return;
                    }
                    listener.onLocation(lat, lng, time.toDate());
                });

        alertsRegistration = db.collection(FirestorePaths.ALERTS)
                .whereEqualTo(FirestorePaths.F_USER_UID, userUid)
                .addSnapshotListener(MetadataChanges.INCLUDE, (snapshot, error) -> {
                    if (gen != generation) return;
                    if (error != null) {
                        listener.onAlertsError(
                                "SOS alerts unavailable: " + FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null) return;

                    List<Alert> all = new ArrayList<>();
                    for (DocumentSnapshot doc : snapshot.getDocuments()) {
                        all.add(toAlert(doc));
                    }
                    Collections.sort(all, (a, b) -> Long.compare(millis(b.time), millis(a.time)));
                    listener.onLatestAlert(all.isEmpty() ? null : all.get(0));

                    if (!seeded) {
                        // First data from the server = alerts that already existed. No notification.
                        for (Alert alert : all) seenAlertIds.add(alert.id);
                        if (!snapshot.getMetadata().isFromCache()) seeded = true;
                        return;
                    }
                    for (DocumentChange change : snapshot.getDocumentChanges()) {
                        if (change.getType() != DocumentChange.Type.ADDED) continue;
                        Alert alert = toAlert(change.getDocument());
                        if (seenAlertIds.add(alert.id)) {
                            if (alert.time != null) {
                                // The server timestamp and this phone's clock can differ.
                                long age = System.currentTimeMillis() - alert.time.getTime();
                                Log.i(SosManager.TAG, "caregiver received alert, server timestamp age " + age + " ms");
                            } else {
                                Log.i(SosManager.TAG, "caregiver received alert");
                            }
                            listener.onNewAlert(alert);
                        }
                    }
                });
    }

    /** Removes every listener. Safe to call many times. */
    public void stop() {
        generation++;
        if (locationRegistration != null) {
            locationRegistration.remove();
            locationRegistration = null;
        }
        if (alertsRegistration != null) {
            alertsRegistration.remove();
            alertsRegistration = null;
        }
    }

    private static Alert toAlert(DocumentSnapshot doc) {
        Double lat = asNumber(doc.get(FirestorePaths.F_LAT));
        Double lng = asNumber(doc.get(FirestorePaths.F_LNG));
        if (!validCoordinates(lat, lng)) {
            lat = null;
            lng = null;
        }
        Timestamp time = doc.getTimestamp(FirestorePaths.F_TIME,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
        return new Alert(doc.getId(), lat, lng, time == null ? null : time.toDate());
    }

    private static Double asNumber(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : null;
    }

    private static boolean validCoordinates(Double lat, Double lng) {
        return lat != null && lng != null
                && !lat.isNaN() && !lng.isNaN()
                && lat >= -90 && lat <= 90
                && lng >= -180 && lng <= 180;
    }

    private static long millis(Date date) {
        return date == null ? 0L : date.getTime();
    }
}
