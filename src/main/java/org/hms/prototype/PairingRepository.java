package org.hms.prototype;

import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.tasks.Task;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.MetadataChanges;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * All Firestore code for caregiver pairing (both the caregiver side and the user side).
 * Schema comes from the B1 Security Rules:
 *   pairingRequests/{id}                      { caregiverUid, linkCode, status, createdAt }
 *   users/{userUid}/caregivers/{caregiverUid} { caregiverUid, linkedAt, status }
 * All callbacks run on the main thread.
 */
public final class PairingRepository {

    /** One pairing request document. */
    public static final class Request {
        public final String id;
        public final String caregiverUid;
        public final String linkCode;
        public final String status;
        public final Date createdAt;   // can be null for a moment
        public final boolean sending;  // true while the write has not reached the server

        Request(String id, String caregiverUid, String linkCode, String status,
                Date createdAt, boolean sending) {
            this.id = id;
            this.caregiverUid = caregiverUid;
            this.linkCode = linkCode;
            this.status = status;
            this.createdAt = createdAt;
            this.sending = sending;
        }
    }

    /** One approved relationship: users/{userUid}/caregivers/{caregiverUid}. */
    public static final class Link {
        public final String userUid;
        public final String caregiverUid;
        public final Date linkedAt;

        Link(String userUid, String caregiverUid, Date linkedAt) {
            this.userUid = userUid;
            this.caregiverUid = caregiverUid;
            this.linkedAt = linkedAt;
        }
    }

    public interface Listener<T> {
        void onData(T data);
        void onError(String message);
    }

    public interface Result {
        void onDone();
        void onError(String message);
        /** Called once if the server has not answered after a few seconds (probably offline). */
        default void onSlow() {}
    }

    private static final long SLOW_MS = 10_000L;

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------------ caregiver side

    /** Caregiver sends a pairing request for a six-digit code. */
    public void sendRequest(String code, List<Request> knownRequests, Result result) {
        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            result.onError("You are not signed in.");
            return;
        }
        if (code == null || !code.matches("[0-9]{6}")) {
            result.onError("Enter all 6 digits of the code.");
            return;
        }
        for (Request known : knownRequests) {
            if (code.equals(known.linkCode)
                    && FirestorePaths.STATUS_PENDING.equals(known.status)) {
                result.onError("You already have a pending request for this code.");
                return;
            }
        }
        Map<String, Object> data = new HashMap<>();
        data.put(FirestorePaths.F_CAREGIVER_UID, me.getUid());
        data.put(FirestorePaths.F_LINK_CODE, code);
        data.put(FirestorePaths.F_STATUS, FirestorePaths.STATUS_PENDING);
        data.put(FirestorePaths.F_CREATED_AT, FieldValue.serverTimestamp());

        // The rules reject the write when the code does not exist (linkCodes is not readable).
        run(db.collection(FirestorePaths.PAIRING_REQUESTS).add(data), result,
                "Code not found, or this account is not allowed to send requests. "
                        + "Check the 6 digits.");
    }

    /** Caregiver deletes their own pending request. */
    public void cancelRequest(String requestId, Result result) {
        run(db.collection(FirestorePaths.PAIRING_REQUESTS).document(requestId).delete(),
                result, "This request can no longer be cancelled.");
    }

    /** Live list of this caregiver's own requests, newest first. */
    public ListenerRegistration listenMyRequests(String caregiverUid,
                                                 Listener<List<Request>> listener) {
        return db.collection(FirestorePaths.PAIRING_REQUESTS)
                .whereEqualTo(FirestorePaths.F_CAREGIVER_UID, caregiverUid)
                .addSnapshotListener(MetadataChanges.INCLUDE, (snapshot, error) -> {
                    if (error != null) {
                        listener.onError(FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null) return;
                    List<Request> list = new ArrayList<>();
                    for (DocumentSnapshot doc : snapshot.getDocuments()) {
                        list.add(toRequest(doc));
                    }
                    Collections.sort(list, (a, b) ->
                            Long.compare(sortTime(b.createdAt), sortTime(a.createdAt)));
                    listener.onData(list);
                });
    }

    /**
     * Live list of the users who approved this caregiver, newest first.
     * The caregiver cannot read linkCodes, so the user's uid comes from the PATH of the
     * relationship document (users/{userUid}/caregivers/{me}) using a collection group query.
     * Needs the extra rule + single-field index described in firestore.rules.
     */
    public ListenerRegistration listenMyLinks(String caregiverUid, Listener<List<Link>> listener) {
        return db.collectionGroup(FirestorePaths.CAREGIVERS)
                .whereEqualTo(FirestorePaths.F_CAREGIVER_UID, caregiverUid)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        listener.onError(FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null) return;
                    listener.onData(toLinks(snapshot.getDocuments(), null));
                });
    }

    // ---------------------------------------------------------------------- user side

    /** Reads this user's own six-digit link code. */
    public void loadMyLinkCode(Listener<String> listener) {
        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            listener.onError("You are not signed in.");
            return;
        }
        db.collection(FirestorePaths.USERS).document(me.getUid()).get()
                .addOnSuccessListener(doc -> {
                    String role = doc.getString(FirestorePaths.F_ROLE);
                    String code = doc.getString(FirestorePaths.F_LINK_CODE);
                    if (!doc.exists() || !FirestorePaths.ROLE_USER.equals(role)
                            || code == null || !code.matches("[0-9]{6}")) {
                        listener.onError("This screen is only for user accounts that have a link code.");
                        return;
                    }
                    listener.onData(code);
                })
                .addOnFailureListener(error -> listener.onError(FirestoreErrors.describe(error)));
    }

    /** Live list of pending requests that match this user's own link code. */
    public ListenerRegistration listenPendingRequests(String myLinkCode,
                                                      Listener<List<Request>> listener) {
        return db.collection(FirestorePaths.PAIRING_REQUESTS)
                .whereEqualTo(FirestorePaths.F_LINK_CODE, myLinkCode)
                .whereEqualTo(FirestorePaths.F_STATUS, FirestorePaths.STATUS_PENDING)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        listener.onError(FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null) return;
                    List<Request> list = new ArrayList<>();
                    for (DocumentSnapshot doc : snapshot.getDocuments()) {
                        list.add(toRequest(doc));
                    }
                    Collections.sort(list, (a, b) ->
                            Long.compare(sortTime(b.createdAt), sortTime(a.createdAt)));
                    listener.onData(list);
                });
    }

    /** Live list of this user's active caregivers. */
    public ListenerRegistration listenMyCaregivers(String userUid, Listener<List<Link>> listener) {
        return db.collection(FirestorePaths.USERS).document(userUid)
                .collection(FirestorePaths.CAREGIVERS)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        listener.onError(FirestoreErrors.describe(error));
                        return;
                    }
                    if (snapshot == null) return;
                    listener.onData(toLinks(snapshot.getDocuments(), userUid));
                });
    }

    /**
     * Approves a request. One batch: the request becomes "approved" AND the relationship
     * document is created, so they cannot get out of sync.
     */
    public void approve(Request request, boolean alreadyLinked, Result result) {
        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            result.onError("You are not signed in.");
            return;
        }
        DocumentReference requestRef =
                db.collection(FirestorePaths.PAIRING_REQUESTS).document(request.id);
        WriteBatch batch = db.batch();
        batch.update(requestRef, FirestorePaths.F_STATUS, FirestorePaths.STATUS_APPROVED);
        if (!alreadyLinked) {
            DocumentReference relationRef = db.collection(FirestorePaths.USERS)
                    .document(me.getUid())
                    .collection(FirestorePaths.CAREGIVERS)
                    .document(request.caregiverUid);
            Map<String, Object> data = new HashMap<>();
            data.put(FirestorePaths.F_CAREGIVER_UID, request.caregiverUid);
            data.put(FirestorePaths.F_LINKED_AT, FieldValue.serverTimestamp());
            data.put(FirestorePaths.F_STATUS, FirestorePaths.STATUS_ACTIVE);
            batch.set(relationRef, data);
        }
        run(batch.commit(), result, "Not allowed. This request may belong to someone else.");
    }

    public void reject(Request request, Result result) {
        run(db.collection(FirestorePaths.PAIRING_REQUESTS).document(request.id)
                        .update(FirestorePaths.F_STATUS, FirestorePaths.STATUS_REJECTED),
                result, "Not allowed. This request may belong to someone else.");
    }

    /** User removes a caregiver (deletes the relationship document). */
    public void unlink(String userUid, String caregiverUid, Result result) {
        run(db.collection(FirestorePaths.USERS).document(userUid)
                        .collection(FirestorePaths.CAREGIVERS).document(caregiverUid).delete(),
                result, "Could not remove this caregiver.");
    }

    // ------------------------------------------------------------------------ helpers

    private <T> void run(Task<T> task, Result result, String deniedMessage) {
        final boolean[] finished = {false};
        Runnable slow = () -> {
            if (!finished[0]) result.onSlow();
        };
        handler.postDelayed(slow, SLOW_MS);
        task.addOnSuccessListener(value -> {
            finished[0] = true;
            handler.removeCallbacks(slow);
            result.onDone();
        }).addOnFailureListener(error -> {
            finished[0] = true;
            handler.removeCallbacks(slow);
            result.onError(FirestoreErrors.isPermissionDenied(error) && deniedMessage != null
                    ? deniedMessage : FirestoreErrors.describe(error));
        });
    }

    private static Request toRequest(DocumentSnapshot doc) {
        Timestamp created = doc.getTimestamp(FirestorePaths.F_CREATED_AT,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
        return new Request(doc.getId(),
                doc.getString(FirestorePaths.F_CAREGIVER_UID),
                doc.getString(FirestorePaths.F_LINK_CODE),
                doc.getString(FirestorePaths.F_STATUS),
                created == null ? null : created.toDate(),
                doc.getMetadata().hasPendingWrites());
    }

    /** knownUserUid == null means "read it from the document path" (collection group query). */
    private static List<Link> toLinks(List<DocumentSnapshot> docs, String knownUserUid) {
        List<Link> links = new ArrayList<>();
        for (DocumentSnapshot doc : docs) {
            if (!FirestorePaths.STATUS_ACTIVE.equals(doc.getString(FirestorePaths.F_STATUS))) {
                continue;
            }
            String userUid = knownUserUid;
            if (userUid == null) {
                // path is users/{userUid}/caregivers/{caregiverUid}
                DocumentReference userDoc = doc.getReference().getParent().getParent();
                if (userDoc == null
                        || !FirestorePaths.USERS.equals(userDoc.getParent().getId())) {
                    continue;
                }
                userUid = userDoc.getId();
            }
            Timestamp linked = doc.getTimestamp(FirestorePaths.F_LINKED_AT,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
            links.add(new Link(userUid, doc.getId(), linked == null ? null : linked.toDate()));
        }
        Collections.sort(links, (a, b) -> Long.compare(sortTime(b.linkedAt), sortTime(a.linkedAt)));
        return links;
    }

    /** A missing time (a write that is still being sent) counts as the newest. */
    private static long sortTime(Date date) {
        return date == null ? Long.MAX_VALUE : date.getTime();
    }
}
