package org.hms.prototype;

/**
 * Every Firestore collection, field and value name used by B2, in one place.
 * These MUST match the Firestore Security Rules exactly (including lowercase roles).
 */
public final class FirestorePaths {
    private FirestorePaths() {}

    // Collections
    public static final String USERS = "users";
    public static final String CAREGIVERS = "caregivers";          // users/{uid}/caregivers
    public static final String PAIRING_REQUESTS = "pairingRequests";
    public static final String LOCATIONS = "locations";            // locations/{userUid}
    public static final String ALERTS = "alerts";                  // alerts/{alertId}

    // Role values written by SignUpActivity (B1)
    public static final String ROLE_USER = "user";
    public static final String ROLE_CAREGIVER = "caregiver";

    // Status values
    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_APPROVED = "approved";
    public static final String STATUS_REJECTED = "rejected";
    public static final String STATUS_ACTIVE = "active";

    // Field names
    public static final String F_NAME = "name";
    public static final String F_ROLE = "role";
    public static final String F_LINK_CODE = "linkCode";
    public static final String F_CAREGIVER_UID = "caregiverUid";
    public static final String F_STATUS = "status";
    public static final String F_CREATED_AT = "createdAt";
    public static final String F_LINKED_AT = "linkedAt";
    public static final String F_USER_UID = "userUid";
    public static final String F_LAT = "lat";
    public static final String F_LNG = "lng";
    public static final String F_TIME = "time";
}
