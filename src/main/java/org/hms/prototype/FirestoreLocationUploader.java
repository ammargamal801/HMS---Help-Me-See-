package org.hms.prototype;

import android.util.Log;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Map;

/**
 * Writes the signed-in user's latest location to locations/{uid}
 * with exactly the fields lat, lng and time (server timestamp).
 * Each write replaces the previous one, so there is always one document per user.
 */
public final class FirestoreLocationUploader implements LocationUploader {
    private static final String TAG = "HMS-Location";

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();

    @Override
    public void upload(double lat, double lng, long timeMillis) {
        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) return; // nobody signed in: nothing to upload
        if (Double.isNaN(lat) || Double.isNaN(lng)
                || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            return; // never upload invalid coordinates
        }
        Map<String, Object> data = new HashMap<>();
        data.put(FirestorePaths.F_LAT, lat);
        data.put(FirestorePaths.F_LNG, lng);
        data.put(FirestorePaths.F_TIME, FieldValue.serverTimestamp());

        db.collection(FirestorePaths.LOCATIONS).document(me.getUid()).set(data)
                .addOnFailureListener(error ->
                        Log.w(TAG, "Location upload failed: " + FirestoreErrors.describe(error)));
    }
}
