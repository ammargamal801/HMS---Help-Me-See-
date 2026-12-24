package org.hms.prototype;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** HTTP client for the ESP32-CAM: polls GET /capture and GET /status in the background. */
final class Esp32ImageSource implements ImageSource {
    /** Both methods run on the UI thread, and never after stop(). */
    interface Listener {
        /** null means readings are currently unavailable. */
        void onStatus(DeviceStatus status);
        void onConnectionLost(FrameSink sink);
        /** The device answered 401 or 403: the key is wrong. Reported once; polling has stopped. */
        void onAuthRejected(FrameSink sink);
    }

    /** The device refused the X-HMS-Key header. Retrying cannot help, so it is not a timeout. */
    static final class AuthRejectedException extends IOException {
        AuthRejectedException(int code) {
            super("Device rejected the key (HTTP " + code + ")");
        }
    }

    interface Connector {
        /** A connected socket; the caller closes it. */
        Socket connect(String host, int port, int timeoutMs) throws IOException;
    }

    private static final String TAG = "HMS esp32";
    private static final long CAPTURE_PERIOD_MS = 500;
    private static final long STATUS_PERIOD_MS = 1000;
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 3000;
    private static final long RESPONSE_DEADLINE_MS = 5000;
    /** Lost = at least this many failed captures in a row, spread over at least this long. */
    private static final int LOST_FAILURES = 3;
    private static final long LOST_AFTER_MS = 5000;
    private static final int MAX_JPEG_BYTES = 1024 * 1024;
    private static final int MAX_STATUS_BYTES = 4096;

    private final String host;
    private final int port;
    private final String keyValue; // X-HMS-Key value; required, never sent as null
    private final Connector connector;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Run current;

    /** address is "ip:port", as returned by DeviceConfig.normalize(). */
    Esp32ImageSource(String address, String keyValue, Connector connector, Listener listener) {
        int colon = address.lastIndexOf(':');
        this.host = address.substring(0, colon);
        this.port = Integer.parseInt(address.substring(colon + 1));
        this.keyValue = keyValue;
        this.connector = connector;
        this.listener = listener;
    }

    @Override
    public void start(FrameSink sink) {
        if (DeviceAuth.APPROVED && !DeviceAuth.isValidKey(keyValue)) {
            throw new IllegalStateException("Device key missing or invalid");
        }
        stop();
        Run run = new Run(sink);
        current = run;
        run.schedule(run::capture, 0);
        run.schedule(run::status, 0);
    }

    @Override
    public void stop() {
        Run run = current;
        current = null;
        if (run != null) run.cancel();
    }

    private final class Run {
        private final FrameSink sink;
        private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2);
        private final Set<Socket> open = new HashSet<>(); // guarded by "this"
        private volatile boolean cancelled;
        private int captureFailures;
        private long failingSince;
        private int statusFailures;
        private boolean terminal; // guarded by "this": lost or rejected was already reported

        private synchronized boolean claimTerminal() {
            if (terminal) return false;
            terminal = true;
            return true;
        }

        private void rejected() {
            if (cancelled || !claimTerminal()) return;
            cancel();
            main.post(() -> {
                if (current == this) listener.onAuthRejected(sink);
            });
        }

        Run(FrameSink sink) {
            this.sink = sink;
        }

        synchronized void schedule(Runnable task, long delayMs) {
            if (!cancelled) executor.schedule(task, delayMs, TimeUnit.MILLISECONDS);
        }

        void cancel() {
            Socket[] inFlight;
            synchronized (this) {
                if (cancelled) return;
                cancelled = true;
                executor.shutdownNow();
                inFlight = open.toArray(new Socket[0]);
            }
            if (inFlight.length == 0) return;
            // Closing a socket can count as network work, so keep it off the UI thread.
            new Thread(() -> {
                for (Socket socket : inFlight) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                        // already closed
                    }
                }
            }).start();
        }

        void capture() {
            long started = SystemClock.elapsedRealtime();
            try {
                if (sink.isReady()) {
                    FrameTiming timing = new FrameTiming(started);
                    byte[] jpeg = fetch("/capture", "image/jpeg", MAX_JPEG_BYTES);
                    timing.responseDone = SystemClock.elapsedRealtime();
                    Bitmap frame = decode(jpeg);
                    timing.decodeDone = SystemClock.elapsedRealtime();
                    captureFailures = 0;
                    if (cancelled) frame.recycle();
                    else sink.onImageReceived(frame, timing);
                }
            } catch (AuthRejectedException error) {
                rejected();
                return;
            } catch (IOException | RuntimeException | OutOfMemoryError error) {
                if (cancelled) return;
                if (captureFailures++ == 0) failingSince = started;
                Log.w(TAG, "Capture failed (" + captureFailures + "): " + error);
                if (captureFailures >= LOST_FAILURES
                        && SystemClock.elapsedRealtime() - failingSince >= LOST_AFTER_MS) {
                    if (!claimTerminal()) return;
                    cancel();
                    main.post(() -> {
                        if (current == this) listener.onConnectionLost(sink);
                    });
                    return;
                }
            }
            long elapsed = SystemClock.elapsedRealtime() - started;
            schedule(this::capture, Math.max(0, CAPTURE_PERIOD_MS - elapsed));
        }

        void status() {
            try {
                byte[] body = fetch("/status", null, MAX_STATUS_BYTES);
                DeviceStatus status = DeviceStatus.parse(new String(body, StandardCharsets.UTF_8));
                statusFailures = 0;
                publish(status);
            } catch (AuthRejectedException error) {
                rejected();
                return;
            } catch (IOException | JSONException | RuntimeException error) {
                if (cancelled) return;
                Log.w(TAG, "Status failed: " + error);
                if (++statusFailures == LOST_FAILURES) publish(null);
            }
            schedule(this::status, STATUS_PERIOD_MS);
        }

        private void publish(DeviceStatus status) {
            main.post(() -> {
                if (current == this && !cancelled) listener.onStatus(status);
            });
        }

        private byte[] fetch(String path, String contentType, int maxBytes) throws IOException {
            long deadline = SystemClock.elapsedRealtime() + RESPONSE_DEADLINE_MS;
            Socket socket = connector.connect(host, port, CONNECT_TIMEOUT_MS);
            synchronized (this) {
                if (cancelled) {
                    socket.close();
                    throw new IOException("Stopped");
                }
                open.add(socket);
            }
            try {
                socket.setSoTimeout(READ_TIMEOUT_MS);
                DeviceHttp.Response response = DeviceHttp.get(socket, host + ":" + port, path,
                        keyValue, maxBytes, deadline, () -> cancelled);
                if (response.code == 401 || response.code == 403) {
                    throw new AuthRejectedException(response.code);
                }
                if (response.code != 200) throw new IOException("HTTP " + response.code);
                if (contentType != null && (response.contentType == null
                        || !response.contentType.toLowerCase(Locale.ROOT).startsWith(contentType))) {
                    throw new IOException("Unexpected Content-Type " + response.contentType);
                }
                return response.body;
            } finally {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // nothing left to release
                }
                synchronized (this) {
                    open.remove(socket);
                }
            }
        }
    }

    /** Checks the start and end markers, so truncated or non-JPEG data is never decoded. */
    static boolean isJpeg(byte[] data) {
        if (data.length < 4 || (data[0] & 255) != 0xff || (data[1] & 255) != 0xd8) return false;
        // Some camera buffers carry a few padding bytes after the end marker.
        for (int i = data.length - 2; i >= Math.max(2, data.length - 34); i--) {
            if ((data[i] & 255) == 0xff && (data[i + 1] & 255) == 0xd9) return true;
        }
        return false;
    }

    private static Bitmap decode(byte[] jpeg) throws IOException {
        if (!isJpeg(jpeg)) throw new IOException("Not a complete JPEG");
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                || bounds.outWidth > 1600 || bounds.outHeight > 1200) {
            throw new IOException("Bad image size " + bounds.outWidth + "x" + bounds.outHeight);
        }
        Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (frame == null) throw new IOException("Cannot decode JPEG");
        if (DeviceConfig.IMAGE_ROTATION == 0) return frame;
        Matrix matrix = new Matrix();
        matrix.postRotate(DeviceConfig.IMAGE_ROTATION);
        Bitmap upright = Bitmap.createBitmap(frame, 0, 0,
                frame.getWidth(), frame.getHeight(), matrix, true);
        if (upright != frame) frame.recycle();
        return upright;
    }
}
