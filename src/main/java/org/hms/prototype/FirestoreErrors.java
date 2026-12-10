package org.hms.prototype;

import com.google.firebase.firestore.FirebaseFirestoreException;

/** Turns Firestore exceptions into short messages a person can understand. */
public final class FirestoreErrors {
    private FirestoreErrors() {}

    public static boolean isPermissionDenied(Throwable error) {
        return error instanceof FirebaseFirestoreException
                && ((FirebaseFirestoreException) error).getCode()
                == FirebaseFirestoreException.Code.PERMISSION_DENIED;
    }

    public static String describe(Throwable error) {
        if (error instanceof FirebaseFirestoreException) {
            switch (((FirebaseFirestoreException) error).getCode()) {
                case UNAVAILABLE:
                case DEADLINE_EXCEEDED:
                    return "No internet connection. Check your network and try again.";
                case PERMISSION_DENIED:
                    return "Not allowed by the database rules.";
                case UNAUTHENTICATED:
                    return "You are signed out. Please log in again.";
                case FAILED_PRECONDITION:
                    return "The database needs an index for this query. "
                            + "Open Logcat, search for \"index\" and open the link in the error.";
                default:
                    break;
            }
        }
        String message = error == null ? null : error.getMessage();
        return message != null ? message : "Unknown error.";
    }
}
