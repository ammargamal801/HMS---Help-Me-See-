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

    YoloDetector(AssetManager assets) throws IOException, OrtException {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            session = environment.createSession(readAsset(assets, "yolox_nano.onnx"), options);
        }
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
        float ratio = Math.min((float) SIZE / bitmap.getWidth(), (float) SIZE / bitmap.getHeight());
        int width = Math.max(1, (int) (bitmap.getWidth() * ratio));
        int height = Math.max(1, (int) (bitmap.getHeight() * ratio));
        Bitmap resized = Bitmap.createScaledBitmap(bitmap, width, height, true);
        resized.getPixels(pixels, 0, width, 0, 0, width, height);
        if (resized != bitmap) resized.recycle();

        // Megvii's ONNX model expects unnormalized BGR with bottom/right padding of 114.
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
            return bestCategory(predictions);
        }
    }

    // Only the highest scoring category is spoken, so overlapping boxes need no suppression.
    static Detection bestCategory(float[][] predictions) {
        float best = CONFIDENCE;
        int category = -1;
        for (float[] row : predictions) {
            float objectness = row[4];
            if (objectness < best) continue;
            for (int i = 0; i < CATEGORIES; i++) {
                float score = objectness * row[5 + i];
                if (score > best) {
                    best = score;
                    category = i;
                }
            }
        }
        return new Detection(category, category < 0 ? 0 : best);
    }

    static final class Detection {
        final int category;
        final float confidence;

        Detection(int category, float confidence) {
            this.category = category;
            this.confidence = confidence;
        }
    }

    @Override
    public synchronized void close() throws OrtException {
        session.close();
    }
}
