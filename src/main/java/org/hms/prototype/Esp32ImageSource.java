package org.hms.prototype;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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
    }

    interface Connector {
        HttpURLConnection open(URL url) throws IOException;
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

    private final String address;
    private final Connector connector;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Run current;

    Esp32ImageSource(String address, Connector connector, Listener listener) {
        this.address = address;
        this.connector = connector;
        this.listener = listener;
    }

    @Override
    public void start(FrameSink sink) {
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
        private final Set<HttpURLConnection> open = new HashSet<>(); // guarded by "this"
        private volatile boolean cancelled;
        private int captureFailures;
        private long failingSince;
        private int statusFailures;

        Run(FrameSink sink) {
            this.sink = sink;
        }

        synchronized void schedule(Runnable task, long delayMs) {
            if (!cancelled) executor.schedule(task, delayMs, TimeUnit.MILLISECONDS);
        }

        void cancel() {
            HttpURLConnection[] inFlight;
            synchronized (this) {
                if (cancelled) return;
                cancelled = true;
                executor.shutdownNow();
                inFlight = open.toArray(new HttpURLConnection[0]);
            }
            if (inFlight.length == 0) return;
            // Closing a socket can count as network work, so keep it off the UI thread.
            new Thread(() -> {
                for (HttpURLConnection connection : inFlight) connection.disconnect();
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
            } catch (IOException | RuntimeException | OutOfMemoryError error) {
                if (cancelled) return;
                if (captureFailures++ == 0) failingSince = started;
                Log.w(TAG, "Capture failed (" + captureFailures + "): " + error);
                if (captureFailures >= LOST_FAILURES
                        && SystemClock.elapsedRealtime() - failingSince >= LOST_AFTER_MS) {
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
            HttpURLConnection connection = connector.open(new URL("http://" + address + path));
            synchronized (this) {
                if (cancelled) throw new IOException("Stopped");
                open.add(connection);
            }
            try {
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Connection", "close");
                int code = connection.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
                String type = connection.getContentType();
                if (contentType != null && (type == null || !type.startsWith(contentType))) {
                    throw new IOException("Unexpected Content-Type " + type);
                }
                int length = connection.getContentLength();
                try (InputStream input = connection.getInputStream();
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] chunk = new byte[8192];
                    int count;
                    while ((count = input.read(chunk)) != -1) {
                        output.write(chunk, 0, count);
                        if (cancelled || output.size() > maxBytes
                                || SystemClock.elapsedRealtime() > deadline) {
                            throw new IOException("Response aborted: stopped, too large or too slow");
                        }
                    }
                    if (output.size() == 0 || (length >= 0 && output.size() != length)) {
                        throw new IOException("Empty or incomplete response");
                    }
                    return output.toByteArray();
                }
            } finally {
                connection.disconnect();
                synchronized (this) {
                    open.remove(connection);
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
