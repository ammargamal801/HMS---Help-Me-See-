package org.hms.prototype;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Runs external bitmaps through the shared YoloDetector, one at a time, with no queue. */
final class BitmapDetectionProcessor {
    /** Runs on the UI thread, and only for the session that is still active. */
    interface Callback {
        /** The callback now owns the frame (for the preview); nothing here touches it again. */
        void onDetection(YoloDetector.Detection detection, FrameTiming timing, Bitmap frame);
        void onError(Throwable error);
    }

    private static final String TAG = "HMS frames";

    private final Future<YoloDetector> detector;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    // Guarded by "this".
    private Session current;
    private boolean busy;
    private boolean released;

    BitmapDetectionProcessor(Future<YoloDetector> detector) {
        this.detector = detector;
    }

    /** Ends any previous session and returns the sink for a new one. */
    synchronized FrameSink start(Callback callback) {
        if (released) throw new IllegalStateException("Processor already shut down");
        current = new Session(callback);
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

    private synchronized boolean submit(Session session, Bitmap bitmap, FrameTiming timing) {
        if (bitmap == null || bitmap.isRecycled()) return false;
        if (current != session || busy) {
            bitmap.recycle();
            return false;
        }
        busy = true;
        worker.execute(() -> analyze(session, bitmap, timing));
        return true;
    }

    private void analyze(Session session, Bitmap frame, FrameTiming timing) {
        boolean handedOver = false;
        try {
            if (!isCurrent(session)) return;
            YoloDetector model = detector.get();
            if (!isCurrent(session)) return;
            timing.inferenceStart = SystemClock.elapsedRealtime();
            YoloDetector.Detection detection = model.detect(frame);
            timing.inferenceDone = SystemClock.elapsedRealtime();
            handedOver = main.post(() -> {
                if (isCurrent(session)) session.callback.onDetection(detection, timing, frame);
                else frame.recycle(); // stale: nobody else has seen it
            });
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError | OutOfMemoryError error) {
            Log.w(TAG, "Detection failed", error);
            main.post(() -> {
                if (isCurrent(session)) session.callback.onError(error);
            });
        } finally {
            if (!handedOver) frame.recycle();
            synchronized (this) {
                busy = false;
            }
        }
    }

    private final class Session implements FrameSink {
        private final Callback callback;

        Session(Callback callback) {
            this.callback = callback;
        }

        @Override
        public boolean isReady() {
            synchronized (BitmapDetectionProcessor.this) {
                return current == this && !busy;
            }
        }

        @Override
        public boolean onImageReceived(Bitmap bitmap, FrameTiming timing) {
            return submit(this, bitmap, timing);
        }
    }
}
