package org.hms.prototype;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The one place for the ESP32 address and network settings. */
final class DeviceConfig {
    /** TEMPORARY placeholder, not a real device. Change it in the app with "Device address". */
    static final String DEFAULT_ADDRESS = "192.168.1.100:8080";
    /** Saved in Speaker.PREFS, so a Settings screen can write the same key. */
    static final String KEY_ADDRESS = "device_address";
    /** Used when no port is typed: the HTTP default. The laptop mock needs ":8080". */
    static final int DEFAULT_PORT = 80;
    /** Clockwise rotation needed to make device images upright (0, 90, 180 or 270). */
    static final int IMAGE_ROTATION = 0;

    private static final Pattern ADDRESS =
            Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?::(\\d{1,5}))?");

    private DeviceConfig() {}

    /**
     * Returns "ip:port", or null unless the text is a local IPv4 address. Cleartext HTTP is
     * permitted by the manifest, so this keeps device requests on the local network.
     */
    static String normalize(String text) {
        if (text == null) return null;
        Matcher match = ADDRESS.matcher(text.trim());
        if (!match.matches()) return null;
        int[] part = new int[4];
        for (int i = 0; i < 4; i++) {
            part[i] = Integer.parseInt(match.group(i + 1));
            if (part[i] > 255) return null;
        }
        int port = match.group(5) == null ? DEFAULT_PORT : Integer.parseInt(match.group(5));
        if (port < 1 || port > 65535) return null;
        boolean local = part[0] == 10 || part[0] == 127
                || (part[0] == 172 && part[1] >= 16 && part[1] <= 31)
                || (part[0] == 192 && part[1] == 168)
                || (part[0] == 169 && part[1] == 254);
        return local ? part[0] + "." + part[1] + "." + part[2] + "." + part[3] + ":" + port : null;
    }

    static String loadAddress(Context context) {
        String saved = normalize(context.getSharedPreferences(Speaker.PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ADDRESS, DEFAULT_ADDRESS));
        return saved == null ? DEFAULT_ADDRESS : saved;
    }

    static void saveAddress(Context context, String address) {
        context.getSharedPreferences(Speaker.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ADDRESS, address).apply();
    }

    /**
     * Connects to the device. Prefers Wi-Fi, because Android may route by mobile data when the
     * Wi-Fi has no internet. A VPN can forbid apps from binding to Wi-Fi (EPERM); then the
     * default route is used.
     */
    static Socket connect(Context context, String host, int port, int timeoutMs) throws IOException {
        Socket socket = null;
        try {
            socket = open(context);
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return socket;
        } catch (IOException | RuntimeException error) {
            if (socket != null) socket.close();
            throw error;
        }
    }

    private static Socket open(Context context) throws IOException {
        ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities != null
                    && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    && canBind(network)) {
                Socket socket = new Socket();
                network.bindSocket(socket);
                return socket;
            }
        }
        // Binding refused, or no Wi-Fi client network (for example this phone is the hotspot).
        return new Socket();
    }

    /** Binds an unconnected socket, which fails at once when Android does not allow it. */
    private static boolean canBind(Network network) {
        try (Socket probe = new Socket()) {
            network.bindSocket(probe);
            return true;
        } catch (IOException refused) {
            return false;
        }
    }

    /** True when the app's current default network is a VPN. */
    static boolean isVpnActive(Context context) {
        ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities active = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return active != null && active.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }
}
