package org.hms.prototype;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Runs externally received bitmaps through the shared YoloDetector, one at a time. */
final class BitmapDetectionProcessor {
    /** Both methods run on the UI thread, and only for the session that is still active. */
    interface Callback {
        void onDetection(YoloDetector.Detection detection);
        void onError(Throwable error);
    }

    private static final String TAG = "HMS frames";
    private static final long MIN_INTERVAL_MS = 280; // same pace as CameraFeed

    private final Future<YoloDetector> detector;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    // Guarded by "this".
    private Session current;
    private boolean busy;
    private boolean released;
    private long nextFrame;

    BitmapDetectionProcessor(Future<YoloDetector> detector) {
        this.detector = detector;
    }

    /** Ends any previous session and returns the sink for a new one. */
    synchronized FrameSink start(Callback callback) {
        if (released) throw new IllegalStateException("Processor already shut down");
        current = new Session(callback);
        nextFrame = 0;
        return current;
    }

    /** Ends the current session. Call on the UI thread so that no queued result can follow it. */
    synchronized void stop() {
        current = null;
    }

    /** Permanent. Does not close the detector, which belongs to the caller. */
    synchronized void shutdown() {
        current = null;
        released = true;
        worker.shutdown();
    }

    private synchronized boolean isCurrent(Session session) {
        return current == session;
    }

    private synchronized void finishFrame() {
        busy = false;
    }

    private boolean submit(Session session, Bitmap bitmap) {
        synchronized (this) {
            long now = SystemClock.elapsedRealtime();
            if (current != session || busy || now < nextFrame) return false;
            if (bitmap == null || bitmap.isRecycled()) return false;
            busy = true;
            nextFrame = now + MIN_INTERVAL_MS;
        }
        Bitmap copy = null;
        boolean queued = false;
        try {
            // A private ARGB_8888 copy: the caller may reuse or recycle its bitmap after we return.
            copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) return false;
            Bitmap frame = copy;
            synchronized (this) {
                if (current != session) return false;
                worker.execute(() -> analyze(session, frame));
                queued = true;
            }
            return true;
        } catch (RuntimeException | OutOfMemoryError error) {
            Log.w(TAG, "Frame dropped", error);
            return false;
        } finally {
            if (!queued) {
                if (copy != null) copy.recycle();
                finishFrame();
            }
        }
    }

    private void analyze(Session session, Bitmap frame) {
        try {
            if (!isCurrent(session)) return;
            YoloDetector model = detector.get();
            if (!isCurrent(session)) return;
            YoloDetector.Detection detection = model.detect(frame);
            main.post(() -> {
                if (isCurrent(session)) session.callback.onDetection(detection);
            });
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError | OutOfMemoryError error) {
            Log.w(TAG, "Detection failed", error);
            main.post(() -> {
                if (isCurrent(session)) session.callback.onError(error);
            });
        } finally {
            frame.recycle();
            finishFrame();
        }
    }

    private final class Session implements FrameSink {
        private final Callback callback;

        Session(Callback callback) {
            this.callback = callback;
        }

        @Override
        public boolean onImageReceived(Bitmap bitmap) {
            return submit(this, bitmap);
        }
    }
}