package org.hms.prototype;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.view.CameraController;
import androidx.camera.view.LifecycleCameraController;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Egyptian banknote recognition screen using CameraX and MoneyDetector (best.onnx).
 */
public final class MoneyActivity extends ComponentActivity {

    private static final String TAG = "HMS_MoneyActivity";
    private static final int CAMERA_PERMISSION_REQUEST = 201;
    private static final int MAX_DECODE_SIDE = 960;

    private PreviewView previewView;
    private TextView resultText;
    private TextView metricsText;
    private Button checkButton;
    private Button repeatButton;
    private Button flashButton;

    private LifecycleCameraController cameraController;
    private ExecutorService workerExecutor;
    private volatile MoneyDetector moneyDetector;
    private volatile boolean modelLoadFinished = false;
    private volatile boolean isDetecting = false;
    private boolean cameraReady = false;
    private String lastSpokenResult = null;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);
        setContentView(R.layout.activity_money);
        Speaker.say("Money. Point your camera at an Egyptian banknote and choose Check money.");

        previewView = findViewById(R.id.moneyPreview);
        resultText = findViewById(R.id.moneyResultText);
        metricsText = findViewById(R.id.moneyMetricsText);
        checkButton = findViewById(R.id.btnCheckMoney);
        repeatButton = findViewById(R.id.btnRepeatMoney);
        flashButton = findViewById(R.id.btnCameraFlash);

        workerExecutor = Executors.newSingleThreadExecutor();
        loadModelAsync();

        checkButton.setOnClickListener(view -> {
            UiKit.feedback(view);
            onCheckMoneyClicked();
        });
        repeatButton.setOnClickListener(view -> onRepeatClicked());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            Speaker.say("Money. Allow camera access to recognize a banknote.");
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
    }

    private void loadModelAsync() {
        workerExecutor.execute(() -> {
            MoneyDetector loaded = new MoneyDetector(getApplicationContext().getAssets());
            moneyDetector = loaded;
            modelLoadFinished = true;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (loaded.isModelAvailable()) {
                    resultText.setText("Ready to scan");
                } else {
                    resultText.setText("Money model unavailable");
                    metricsText.setText("Place best.onnx inside src/main/assets");
                }
            });
        });
    }

    private void startCamera() {
        try {
            cameraController = new LifecycleCameraController(this);
            cameraController.setEnabledUseCases(CameraController.IMAGE_CAPTURE);
            cameraController.setImageCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY);
            cameraController.setCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA);
            previewView.setController(cameraController);
            cameraController.bindToLifecycle(this);
            CameraButtons.connect(this, previewView, cameraController, flashButton, null, null);
            cameraReady = true;
        } catch (RuntimeException exception) {
            cameraReady = false;
            resultText.setText("Camera unavailable");
            metricsText.setText(exception.getMessage());
            Speaker.say("Camera unavailable");
        }
    }

    private void onCheckMoneyClicked() {
        if (isDetecting) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
            Speaker.say("Camera permission is needed");
            return;
        }
        if (!cameraReady || cameraController == null) {
            Speaker.say("Camera is not ready yet");
            return;
        }
        if (!modelLoadFinished) {
            Speaker.say("Loading model, please wait");
            return;
        }
        MoneyDetector detector = moneyDetector;
        if (detector == null || !detector.isModelAvailable()) {
            Speaker.say("Money model is not installed");
            return;
        }

        isDetecting = true;
        checkButton.setEnabled(false);
        resultText.setText("Checking...");
        metricsText.setText("Capturing and running model...");

        final long totalStartNs = SystemClock.elapsedRealtimeNanos();
        cameraController.takePicture(
                workerExecutor,
                new ImageCapture.OnImageCapturedCallback() {
                    @Override
                    public void onCaptureSuccess(ImageProxy imageProxy) {
                        Bitmap bitmap = null;
                        try {
                            bitmap = toUprightBitmap(imageProxy);
                        } catch (Exception error) {
                            Log.e(TAG, "Failed to decode captured image", error);
                        } finally {
                            imageProxy.close();
                        }

                        if (bitmap == null) {
                            postResult("Capture failed", "Could not read camera frame", "Not sure, try again");
                            return;
                        }

                        try {
                            MoneyDetector.DetectionResult detection = detector.detect(bitmap);
                            long totalMs = Math.max(
                                    1L,
                                    (SystemClock.elapsedRealtimeNanos() - totalStartNs) / 1_000_000L
                            );
                            int confidencePct = Math.round(detection.confidence * 100f);
                            String metrics = String.format(
                                    Locale.US,
                                    "Confidence: %d%% • Model: %d ms • Total: %d ms",
                                    confidencePct,
                                    detection.processingTimeMs,
                                    totalMs
                            );
                            Log.i(TAG, String.format(
                                    Locale.US,
                                    "Detection matched=%s label=%s confidence=%.3f modelMs=%d totalMs=%d",
                                    detection.matched,
                                    detection.rawLabel,
                                    detection.confidence,
                                    detection.processingTimeMs,
                                    totalMs
                            ));
                            postResult(detection.displayText, metrics, detection.speechText);
                        } catch (Exception error) {
                            Log.e(TAG, "Money inference failed", error);
                            postResult("Detection error", error.getMessage(), "Not sure, try again");
                        } finally {
                            if (!bitmap.isRecycled()) {
                                bitmap.recycle();
                            }
                        }
                    }

                    @Override
                    public void onError(ImageCaptureException exception) {
                        Log.e(TAG, "Image capture failed", exception);
                        postResult("Capture failed", exception.getMessage(), "Not sure, try again");
                    }
                }
        );
    }

    private void onRepeatClicked() {
        if (lastSpokenResult != null) {
            Speaker.say(lastSpokenResult);
        } else {
            Speaker.say("No result yet. Tap Check money first.");
        }
    }

    private void postResult(String display, String metrics, String speech) {
        runOnUiThread(() -> {
            isDetecting = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            checkButton.setEnabled(true);
            resultText.setText(display);
            metricsText.setText(metrics != null ? metrics : "");
            lastSpokenResult = speech;
            Speaker.say(speech);
        });
    }

    private static Bitmap toUprightBitmap(ImageProxy imageProxy) {
        Bitmap raw;
        if (imageProxy.getFormat() == ImageFormat.JPEG && imageProxy.getPlanes().length > 0) {
            ByteBuffer buffer = imageProxy.getPlanes()[0].getBuffer();
            byte[] jpegBytes = new byte[buffer.remaining()];
            buffer.get(jpegBytes);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.length, bounds);

            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight);
            raw = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.length, decodeOpts);
        } else {
            raw = imageProxy.toBitmap();
        }

        if (raw == null) {
            return null;
        }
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

    private static int computeSampleSize(int width, int height) {
        int sampleSize = 1;
        int maxDim = Math.max(width, height);
        while ((maxDim / sampleSize) > MAX_DECODE_SIDE) {
            sampleSize *= 2;
        }
        return sampleSize;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                resultText.setText("Camera permission is needed.");
                metricsText.setText("Allow camera access in settings to scan banknotes.");
                Speaker.say("Camera permission is needed");
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (cameraController != null) {
            cameraController.unbind();
        }
        if (workerExecutor != null) {
            workerExecutor.execute(() -> {
                if (moneyDetector != null) {
                    try {
                        moneyDetector.close();
                    } catch (Exception ignored) {
                    }
                }
            });
            workerExecutor.shutdown();
        }
        Speaker.stop();
        super.onDestroy();
    }
}
