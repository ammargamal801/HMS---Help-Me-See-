package org.hms.prototype;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.util.List;

/** Shared helpers for ML Kit face detection and upright face bitmap cropping. */
final class FaceCropper {

    private FaceCropper() {}

    static void detect(FaceDetector detector, InputImage image, ImageProxy frame,
                       java.util.concurrent.Executor worker, java.util.function.BooleanSupplier closing,
                       java.util.function.Consumer<List<Face>> onFaces, Runnable onFailure) {
        detector.process(image).addOnCompleteListener(Runnable::run, task -> {
            try {
                worker.execute(() -> {
                    try {
                        if (closing.getAsBoolean()) return;
                        if (task.isSuccessful()) onFaces.accept(task.getResult());
                        else if (!task.isCanceled()) onFailure.run();
                    } finally {
                        frame.close();
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException stopped) {
                // A detector result can arrive after the activity shuts down its worker.
                frame.close();
            }
        });
    }

    static FaceDetector createDetector() {
        FaceDetectorOptions options = new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.15f)
                .build();
        return FaceDetection.getClient(options);
    }

    static Face pickLargestFace(List<Face> faces) {
        if (faces == null || faces.isEmpty()) {
            return null;
        }
        Face largest = faces.get(0);
        int largestArea = areaOf(largest.getBoundingBox());
        for (int i = 1; i < faces.size(); i++) {
            Face candidate = faces.get(i);
            int area = areaOf(candidate.getBoundingBox());
            if (area > largestArea) {
                largest = candidate;
                largestArea = area;
            }
        }
        return largest;
    }

    static Bitmap imageProxyToUprightBitmap(ImageProxy imageProxy) {
        Bitmap raw = imageProxy.toBitmap();
        int rotation = imageProxy.getImageInfo().getRotationDegrees();
        if (rotation == 0) {
            return raw;
        }
        Matrix matrix = new Matrix();
        matrix.postRotate(rotation);
        Bitmap rotated = Bitmap.createBitmap(
                raw, 0, 0, raw.getWidth(), raw.getHeight(), matrix, true
        );
        if (rotated != raw) {
            raw.recycle();
        }
        return rotated;
    }

    static Bitmap cropFace(Bitmap uprightBitmap, Rect boundingBox) {
        if (uprightBitmap == null || boundingBox == null) {
            return null;
        }
        int imgW = uprightBitmap.getWidth();
        int imgH = uprightBitmap.getHeight();
        int padX = Math.round(boundingBox.width() * 0.10f);
        int padY = Math.round(boundingBox.height() * 0.10f);

        int left = Math.max(0, boundingBox.left - padX);
        int top = Math.max(0, boundingBox.top - padY);
        int right = Math.min(imgW, boundingBox.right + padX);
        int bottom = Math.min(imgH, boundingBox.bottom + padY);

        int width = right - left;
        int height = bottom - top;
        if (width <= 0 || height <= 0) {
            return null;
        }
        return Bitmap.createBitmap(uprightBitmap, left, top, width, height);
    }

    private static int areaOf(Rect rect) {
        return Math.max(0, rect.width()) * Math.max(0, rect.height());
    }
}

