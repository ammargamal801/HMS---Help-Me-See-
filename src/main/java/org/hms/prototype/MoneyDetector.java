package org.hms.prototype;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/**
 * Runs the Ultralytics YOLO11s Egyptian currency detection model (best.onnx) via ONNX Runtime.
 * Output tensor layout is [1, 4 + 6, numBoxes] for classes:
 * 0: 100Egp, 1: 10Egp, 2: 200Egp, 3: 20Egp, 4: 50Egp, 5: 5Egp.
 */
public final class MoneyDetector implements AutoCloseable {

    private static final String TAG = "HMS_MoneyDetector";
    public static final String MODEL_ASSET_NAME = "best.onnx";
    public static final float CONFIDENCE_THRESHOLD = 0.50f;

    private static final int DEFAULT_INPUT_SIZE = 640;
    private static final int BOX_COORDS = 4;
    private static final float LETTERBOX_PAD = 114.0f / 255.0f;

    private static final String[] RAW_LABELS = {
            "100Egp", "10Egp", "200Egp", "20Egp", "50Egp", "5Egp"
    };
    private static final String[] DISPLAY_LABELS = {
            "100 pounds", "10 pounds", "200 pounds", "20 pounds", "50 pounds", "5 pounds"
    };
    private static final String[] SPEECH_LABELS = {
            "One hundred pounds",
            "Ten pounds",
            "Two hundred pounds",
            "Twenty pounds",
            "Fifty pounds",
            "Five pounds"
    };
    private static final int CLASS_COUNT = RAW_LABELS.length;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String inputName;
    private final int inputWidth;
    private final int inputHeight;
    private final boolean isNchw;
    private final int[] pixels;
    private final float[] inputData;

    public MoneyDetector(AssetManager assets) {
        OrtSession loadedSession = null;
        String resolvedInput = "images";
        int width = DEFAULT_INPUT_SIZE;
        int height = DEFAULT_INPUT_SIZE;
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
                            height = shape[2] > 0 ? (int) shape[2] : DEFAULT_INPUT_SIZE;
                            width = shape[3] > 0 ? (int) shape[3] : DEFAULT_INPUT_SIZE;
                        } else if (shape[3] == 3) {
                            nchw = false;
                            height = shape[1] > 0 ? (int) shape[1] : DEFAULT_INPUT_SIZE;
                            width = shape[2] > 0 ? (int) shape[2] : DEFAULT_INPUT_SIZE;
                        }
                    }
                }
            }
        } catch (IOException | OrtException error) {
            Log.w(TAG, "Money model not ready (" + MODEL_ASSET_NAME + "): " + error.getMessage());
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
        int area = width * height;
        this.pixels = new int[area];
        this.inputData = new float[area * 3];
    }

    public boolean isModelAvailable() {
        return session != null;
    }

    public synchronized DetectionResult detect(Bitmap bitmap) throws OrtException {
        if (session == null || bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return DetectionResult.notSure(0f, 0L);
        }

        long startNs = SystemClock.elapsedRealtimeNanos();
        prepareInput(bitmap);

        long[] shape = isNchw
                ? new long[]{1, 3, inputHeight, inputWidth}
                : new long[]{1, inputHeight, inputWidth, 3};

        float[][][] outputTensor;
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(inputData), shape);
             OrtSession.Result result = session.run(Collections.singletonMap(inputName, tensor))) {
            outputTensor = (float[][][]) result.get(0).getValue();
        }

        long elapsedMs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L);
        if (outputTensor == null || outputTensor.length == 0 || outputTensor[0] == null) {
            return DetectionResult.notSure(0f, elapsedMs);
        }
        return parsePredictions(outputTensor[0], elapsedMs);
    }

    private void prepareInput(Bitmap bitmap) {
        float scale = Math.min(
                (float) inputWidth / bitmap.getWidth(),
                (float) inputHeight / bitmap.getHeight()
        );
        int scaledWidth = Math.max(1, Math.round(bitmap.getWidth() * scale));
        int scaledHeight = Math.max(1, Math.round(bitmap.getHeight() * scale));
        int padX = (inputWidth - scaledWidth) / 2;
        int padY = (inputHeight - scaledHeight) / 2;

        Bitmap resized = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true);
        resized.getPixels(pixels, 0, scaledWidth, 0, 0, scaledWidth, scaledHeight);
        if (resized != bitmap) {
            resized.recycle();
        }

        Arrays.fill(inputData, LETTERBOX_PAD);
        int area = inputWidth * inputHeight;

        for (int y = 0; y < scaledHeight; y++) {
            int dstY = padY + y;
            int srcRow = y * scaledWidth;
            int dstRow = dstY * inputWidth;
            for (int x = 0; x < scaledWidth; x++) {
                int rgb = pixels[srcRow + x];
                float r = ((rgb >> 16) & 0xff) / 255.0f;
                float g = ((rgb >> 8) & 0xff) / 255.0f;
                float b = (rgb & 0xff) / 255.0f;
                int dstIndex = dstRow + padX + x;
                if (isNchw) {
                    inputData[dstIndex] = r;
                    inputData[area + dstIndex] = g;
                    inputData[2 * area + dstIndex] = b;
                } else {
                    int base = dstIndex * 3;
                    inputData[base] = r;
                    inputData[base + 1] = g;
                    inputData[base + 2] = b;
                }
            }
        }
    }

    static DetectionResult parsePredictions(float[][] predictions, long elapsedMs) {
        if (predictions.length == 0) {
            return DetectionResult.notSure(0f, elapsedMs);
        }

        int bestClass = -1;
        float bestConfidence = 0f;
        int expectedChannels = BOX_COORDS + CLASS_COUNT;

        if (predictions.length == expectedChannels) {
            // Ultralytics standard ONNX layout: [4 + numClasses][numBoxes]
            int numBoxes = predictions[0].length;
            for (int box = 0; box < numBoxes; box++) {
                for (int c = 0; c < CLASS_COUNT; c++) {
                    float score = predictions[BOX_COORDS + c][box];
                    if (score > bestConfidence) {
                        bestConfidence = score;
                        bestClass = c;
                    }
                }
            }
        } else if (predictions[0].length >= expectedChannels) {
            // Fallback for transposed layout: [numBoxes][4 + numClasses]
            for (float[] row : predictions) {
                for (int c = 0; c < CLASS_COUNT; c++) {
                    float score = row[BOX_COORDS + c];
                    if (score > bestConfidence) {
                        bestConfidence = score;
                        bestClass = c;
                    }
                }
            }
        } else {
            Log.w(TAG, "Unexpected YOLO output shape: [" + predictions.length + ", "
                    + predictions[0].length + "]");
            return DetectionResult.notSure(0f, elapsedMs);
        }

        if (bestClass < 0 || bestConfidence < CONFIDENCE_THRESHOLD) {
            return DetectionResult.notSure(bestConfidence, elapsedMs);
        }

        return new DetectionResult(
                true,
                bestClass,
                RAW_LABELS[bestClass],
                DISPLAY_LABELS[bestClass],
                SPEECH_LABELS[bestClass],
                bestConfidence,
                elapsedMs
        );
    }

    @Override
    public synchronized void close() throws OrtException {
        if (session != null) {
            session.close();
        }
    }

    public static final class DetectionResult {
        public final boolean matched;
        public final int classIndex;
        public final String rawLabel;
        public final String displayText;
        public final String speechText;
        public final float confidence;
        public final long processingTimeMs;

        DetectionResult(
                boolean matched,
                int classIndex,
                String rawLabel,
                String displayText,
                String speechText,
                float confidence,
                long processingTimeMs
        ) {
            this.matched = matched;
            this.classIndex = classIndex;
            this.rawLabel = rawLabel;
            this.displayText = displayText;
            this.speechText = speechText;
            this.confidence = confidence;
            this.processingTimeMs = processingTimeMs;
        }

        static DetectionResult notSure(float highestConfidence, long processingTimeMs) {
            return new DetectionResult(
                    false,
                    -1,
                    "",
                    "Not sure, try again",
                    "Not sure, try again",
                    highestConfidence,
                    processingTimeMs
            );
        }
    }
}
