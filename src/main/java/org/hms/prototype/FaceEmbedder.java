package org.hms.prototype;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.util.Log;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.Map;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/**
 * Extracts L2-normalized face embeddings using MobileFaceNet (.onnx) via ONNX Runtime.
 * Degrades gracefully when the model asset is not bundled yet.
 */
final class FaceEmbedder implements AutoCloseable {

    private static final String TAG = "HMS_FaceEmbedder";
    static final String MODEL_ASSET_NAME = "mobilefacenet.onnx";
    private static final int DEFAULT_SIZE = 112;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String inputName;
    private final int inputWidth;
    private final int inputHeight;
    private final boolean isNchw;

    FaceEmbedder(AssetManager assets) {
        OrtSession loadedSession = null;
        String resolvedInput = "input";
        int width = DEFAULT_SIZE;
        int height = DEFAULT_SIZE;
        boolean nchw = true;

        try {
            byte[] modelBytes = YoloDetector.readAsset(assets, MODEL_ASSET_NAME);
            try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                options.setIntraOpNumThreads(2);
                loadedSession = environment.createSession(modelBytes, options);
            }

            Map<String, NodeInfo> inputs = loadedSession.getInputInfo();
            if (!inputs.isEmpty()) {
                Map.Entry<String, NodeInfo> first = inputs.entrySet().iterator().next();
                resolvedInput = first.getKey();
                if (first.getValue().getInfo() instanceof TensorInfo) {
                    long[] shape = ((TensorInfo) first.getValue().getInfo()).getShape();
                    if (shape.length == 4) {
                        if (shape[1] == 3) {
                            nchw = true;
                            height = shape[2] > 0 ? (int) shape[2] : DEFAULT_SIZE;
                            width = shape[3] > 0 ? (int) shape[3] : DEFAULT_SIZE;
                        } else if (shape[3] == 3) {
                            nchw = false;
                            height = shape[1] > 0 ? (int) shape[1] : DEFAULT_SIZE;
                            width = shape[2] > 0 ? (int) shape[2] : DEFAULT_SIZE;
                        }
                    }
                }
            }
        } catch (IOException | OrtException e) {
            Log.w(TAG, "MobileFaceNet model not ready (" + MODEL_ASSET_NAME + "): " + e.getMessage());
            if (loadedSession != null) {
                try {
                    loadedSession.close();
                } catch (OrtException ignored) {
                }
                loadedSession = null;
            }
        }

        this.session = loadedSession;
        this.inputName = resolvedInput;
        this.inputWidth = width;
        this.inputHeight = height;
        this.isNchw = nchw;
    }

    boolean isModelAvailable() {
        return session != null;
    }

    synchronized float[] getEmbedding(Bitmap faceBitmap) throws OrtException {
        if (session == null || faceBitmap == null) {
            return null;
        }

        Bitmap resized = Bitmap.createScaledBitmap(faceBitmap, inputWidth, inputHeight, true);
        int area = inputWidth * inputHeight;
        int[] pixels = new int[area];
        resized.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight);
        if (resized != faceBitmap) {
            resized.recycle();
        }

        float[] inputData = new float[area * 3];
        if (isNchw) {
            for (int i = 0; i < area; i++) {
                int px = pixels[i];
                inputData[i] = (((px >> 16) & 0xff) - 127.5f) / 128.0f;
                inputData[area + i] = (((px >> 8) & 0xff) - 127.5f) / 128.0f;
                inputData[2 * area + i] = ((px & 0xff) - 127.5f) / 128.0f;
            }
        } else {
            for (int i = 0; i < area; i++) {
                int px = pixels[i];
                int base = i * 3;
                inputData[base] = (((px >> 16) & 0xff) - 127.5f) / 128.0f;
                inputData[base + 1] = (((px >> 8) & 0xff) - 127.5f) / 128.0f;
                inputData[base + 2] = ((px & 0xff) - 127.5f) / 128.0f;
            }
        }

        long[] shape = isNchw
                ? new long[]{1, 3, inputHeight, inputWidth}
                : new long[]{1, inputHeight, inputWidth, 3};

        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(inputData), shape);
             OrtSession.Result result = session.run(Collections.singletonMap(inputName, tensor))) {
            float[][] output = (float[][]) result.get(0).getValue();
            return FaceStore.l2Normalize(output[0]);
        }
    }

    @Override
    public synchronized void close() throws OrtException {
        if (session != null) {
            session.close();
        }
    }
}

