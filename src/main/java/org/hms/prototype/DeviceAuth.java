package org.hms.prototype;

/**
 * X-HMS-Key request header for the device API, sent on every device request.
 *
 * The key comes from hms.device.key in the git-ignored local.properties, through
 * BuildConfig.HMS_DEVICE_KEY. It is compiled into the APK, so this keeps it out of Git but is
 * NOT secure storage, and the header travels over plain HTTP on the local network. Never log it.
 * No request is ever sent without it while APPROVED is true.
 */
final class DeviceAuth {
    static final boolean APPROVED = true;
    static final String HEADER = "X-HMS-Key";

    private DeviceAuth() {}

    /** The header value to send, or null when it is unusable (see configurationError). */
    static String keyForRequests() {
        return APPROVED && configurationError() == null ? BuildConfig.HMS_DEVICE_KEY : null;
    }

    /** A message for the user when the key is unusable; never contains the key. */
    static String configurationError() {
        if (!APPROVED) return null;
        String key = BuildConfig.HMS_DEVICE_KEY;
        if (key.isEmpty()) return "The device key is missing. Add hms.device.key to local.properties.";
        if (!isValidKey(key)) return "The device key contains invalid characters.";
        return null;
    }

    /** Printable ASCII only, which also rules out header injection. */
    static boolean isValidKey(String key) {
        if (key == null || key.isEmpty()) return false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < 0x21 || c > 0x7e) return false;
        }
        return true;
    }
}
