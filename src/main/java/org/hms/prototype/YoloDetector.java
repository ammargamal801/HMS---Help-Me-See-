package org.hms.prototype;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.res.AssetManager;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;

final class YoloDetector implements AutoCloseable {
    private static final int SIZE = 416;
    private static final int AREA = SIZE * SIZE;
    private static final int CATEGORIES = 80;
    private static final float CONFIDENCE = 0.40f;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final float[] input = new float[AREA * 3];
    private final int[] pixels = new int[AREA];
    private volatile int targetCategory = -1;

    YoloDetector(AssetManager assets) throws IOException, OrtException {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            session = environment.createSession(readAsset(assets, "yolox_nano.onnx"), options);
        }
    }

    void setTargetCategory(int category) {
        this.targetCategory = category;
    }

    static byte[] readAsset(AssetManager assets, String name) throws IOException {
        try (InputStream stream = assets.open(name); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[16384];
            int count;
            while ((count = stream.read(chunk)) != -1) bytes.write(chunk, 0, count);
            return bytes.toByteArray();
        }
    }

    synchronized Detection detect(Bitmap bitmap) throws OrtException {
        long startMs = System.currentTimeMillis();

        float ratio = Math.min((float) SIZE / bitmap.getWidth(), (float) SIZE / bitmap.getHeight());
        int width = Math.max(1, (int) (bitmap.getWidth() * ratio));
        int height = Math.max(1, (int) (bitmap.getHeight() * ratio));
        Bitmap resized = Bitmap.createScaledBitmap(bitmap, width, height, true);
        resized.getPixels(pixels, 0, width, 0, 0, width, height);
        if (resized != bitmap) resized.recycle();

        Arrays.fill(input, 114);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = pixels[y * width + x];
                int index = y * SIZE + x;
                input[index] = rgb & 255;
                input[AREA + index] = (rgb >> 8) & 255;
                input[2 * AREA + index] = (rgb >> 16) & 255;
            }
        }

        long[] shape = {1, 3, SIZE, SIZE};
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape);
             OrtSession.Result output = session.run(Collections.singletonMap("images", tensor))) {
            float[][] predictions = ((float[][][]) output.get(0).getValue())[0];
            long elapsedMs = System.currentTimeMillis() - startMs;
            return bestCategory(predictions, width, height, targetCategory, elapsedMs);
        }
    }

    private static boolean isRawGridOutput(float[][] predictions) {
        if (predictions.length != 3549) return false;
        int start = Math.max(0, predictions.length - 20);
        for (int i = start; i < predictions.length; i++) {
            if (Math.abs(predictions[i][0]) > 20.0f) return false;
            if (Math.abs(predictions[i][1]) > 20.0f) return false;
        }
        return true;
    }

    static Detection bestCategory(float[][] predictions, int imageWidth, int imageHeight,
                                  int target, long elapsedMs) {
        float best = CONFIDENCE;
        int category = -1;
        float bestCx = 0f;
        float bestCy = 0f;
        float bestW = 0f;
        float bestH = 0f;

        int[] strides = {8, 16, 32};
        int rowIndex = 0;
        boolean rawGrid = isRawGridOutput(predictions);

        for (int stride : strides) {
            int gridSize = SIZE / stride;
            for (int gy = 0; gy < gridSize; gy++) {
                for (int gx = 0; gx < gridSize; gx++) {
                    if (rowIndex >= predictions.length) break;
                    float[] row = predictions[rowIndex++];
                    float objectness = row[4];
                    if (objectness < best) continue;

                    int matchedCat = -1;
                    float matchedScore = best;

                    if (target >= 0) {
                        float score = objectness * row[5 + target];
                        if (score > matchedScore) {
                            matchedScore = score;
                            matchedCat = target;
                        }
                    } else {
                        for (int i = 0; i < CATEGORIES; i++) {
                            float score = objectness * row[5 + i];
                            if (score > matchedScore) {
                                matchedScore = score;
                                matchedCat = i;
                            }
                        }
                    }

                    if (matchedCat >= 0) {
                        best = matchedScore;
                        category = matchedCat;
                        if (rawGrid) {
                            bestCx = (row[0] + gx) * stride;
                            bestCy = (row[1] + gy) * stride;
                            bestW = (float) Math.exp(row[2]) * stride;
                            bestH = (float) Math.exp(row[3]) * stride;
                        } else {
                            bestCx = row[0];
                            bestCy = row[1];
                            bestW = row[2];
                            bestH = row[3];
                        }
                    }
                }
            }
        }

        if (category < 0) {
            return new Detection(-1, 0f, 0f, 0f, 0f, 0f, 0f, imageWidth, elapsedMs);
        }

        float normLeft = clamp01((bestCx - bestW / 2f) / imageWidth);
        float normTop = clamp01((bestCy - bestH / 2f) / imageHeight);
        float normRight = clamp01((bestCx + bestW / 2f) / imageWidth);
        float normBottom = clamp01((bestCy + bestH / 2f) / imageHeight);

        return new Detection(category, best, bestCx, normLeft, normTop, normRight, normBottom,
                imageWidth, elapsedMs);
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    static final class Detection {
        final int category;
        final float confidence;
        final float centerX;
        final float normLeft;
        final float normTop;
        final float normRight;
        final float normBottom;
        final int imageWidth;
        final long inferenceMs;

        Detection(int category, float confidence, float centerX,
                  float normLeft, float normTop, float normRight, float normBottom,
                  int imageWidth, long inferenceMs) {
            this.category = category;
            this.confidence = confidence;
            this.centerX = centerX;
            this.normLeft = normLeft;
            this.normTop = normTop;
            this.normRight = normRight;
            this.normBottom = normBottom;
            this.imageWidth = imageWidth;
            this.inferenceMs = inferenceMs;
        }

        String position() {
            if (centerX < imageWidth / 3f) return "on your left";
            if (centerX < (imageWidth * 2f) / 3f) return "ahead";
            return "on your right";
        }
    }

    @Override
    public synchronized void close() throws OrtException {
        session.close();
    }
}
