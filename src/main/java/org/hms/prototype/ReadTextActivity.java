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

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline English text recognition (OCR) screen using CameraX and Google ML Kit Text Recognition v2.
 */
public final class ReadTextActivity extends ComponentActivity {

    private static final String TAG = "HMS_ReadTextActivity";
    private static final int CAMERA_PERMISSION_REQUEST = 202;
    private static final int MAX_DECODE_SIDE = 1280;
    private static final String NO_TEXT_MESSAGE = "No text found, move the phone closer";

    private PreviewView previewView;
    private TextView resultText;
    private TextView metricsText;
    private Button readButton;
    private Button repeatButton;
    private Button stopButton;
    private Button flashButton;

    private LifecycleCameraController cameraController;
    private ExecutorService workerExecutor;
    private TextRecognizer textRecognizer;

    private volatile boolean isProcessing = false;
    private boolean cameraReady = false;
    private String lastSpokenText = null;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);
        setContentView(R.layout.activity_read_text);

        previewView = findViewById(R.id.readTextPreview);
        resultText = findViewById(R.id.readTextResult);
        metricsText = findViewById(R.id.readTextMetrics);
        readButton = findViewById(R.id.btnReadText);
        repeatButton = findViewById(R.id.btnRepeatText);
        stopButton = findViewById(R.id.btnStopSpeech);
        flashButton = findViewById(R.id.btnCameraFlash);

        workerExecutor = Executors.newSingleThreadExecutor();
        textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

        readButton.setOnClickListener(view -> {
            UiKit.feedback(view);
            onReadClicked();
        });
        repeatButton.setOnClickListener(view -> onRepeatClicked());
        stopButton.setOnClickListener(view -> onStopClicked());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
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
            resultText.setText("Point camera at text and tap Read");
        } catch (RuntimeException exception) {
            cameraReady = false;
            Log.e(TAG, "Camera unavailable", exception);
            resultText.setText("Camera unavailable");
            metricsText.setText(exception.getMessage() != null ? exception.getMessage() : "");
            Speaker.say("Camera unavailable");
        }
    }

    private void onReadClicked() {
        if (isProcessing) {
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

        isProcessing = true;
        readButton.setEnabled(false);
        resultText.setText("Reading...");
        metricsText.setText("Capturing image and recognizing text...");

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
                            postResult(
                                    "Capture failed",
                                    "Could not read camera frame",
                                    "Could not capture image, please try again",
                                    false
                            );
                            return;
                        }

                        runTextRecognition(bitmap, totalStartNs);
                    }

                    @Override
                    public void onError(ImageCaptureException exception) {
                        Log.e(TAG, "Image capture failed", exception);
                        postResult(
                                "Capture failed",
                                exception.getMessage() != null ? exception.getMessage() : "",
                                "Could not capture image, please try again",
                                false
                        );
                    }
                }
        );
    }

    private void runTextRecognition(Bitmap bitmap, long totalStartNs) {
        if (isFinishing() || isDestroyed() || textRecognizer == null) {
            if (!bitmap.isRecycled()) {
                bitmap.recycle();
            }
            isProcessing = false;
            return;
        }

        final long ocrStartNs = SystemClock.elapsedRealtimeNanos();
        InputImage inputImage = InputImage.fromBitmap(bitmap, 0);

        textRecognizer.process(inputImage)
                .addOnSuccessListener(visionText -> {
                    long ocrMs = Math.max(
                            1L,
                            (SystemClock.elapsedRealtimeNanos() - ocrStartNs) / 1_000_000L
                    );
                    long totalMs = Math.max(
                            1L,
                            (SystemClock.elapsedRealtimeNanos() - totalStartNs) / 1_000_000L
                    );

                    String recognized = extractOrderedText(visionText);
                    if (recognized.isEmpty()) {
                        String metrics = String.format(
                                Locale.US,
                                "ML Kit: %d ms • Total: %d ms",
                                ocrMs,
                                totalMs
                        );
                        Log.i(TAG, "No text detected. " + metrics);
                        postResult(NO_TEXT_MESSAGE, metrics, NO_TEXT_MESSAGE, false);
                    } else {
                        String metrics = String.format(
                                Locale.US,
                                "Chars: %d • ML Kit: %d ms • Total: %d ms",
                                recognized.length(),
                                ocrMs,
                                totalMs
                        );
                        Log.i(TAG, "Recognized text (" + metrics + "): " + recognized);
                        postResult(recognized, metrics, recognized, true);
                    }
                })
                .addOnFailureListener(error -> {
                    Log.e(TAG, "ML Kit text recognition failed", error);
                    postResult(
                            "Text recognition error",
                            error.getMessage() != null ? error.getMessage() : "",
                            "Could not read text, please try again",
                            false
                    );
                })
                .addOnCompleteListener(task -> {
                    if (!bitmap.isRecycled()) {
                        bitmap.recycle();
                    }
                });
    }

    private static String extractOrderedText(Text visionText) {
        if (visionText == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Text.TextBlock block : visionText.getTextBlocks()) {
            String blockText = block.getText();
            if (blockText != null) {
                String trimmed = blockText.trim();
                if (!trimmed.isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(trimmed);
                }
            }
        }
        String result = sb.toString().trim();
        if (result.isEmpty() && visionText.getText() != null) {
            result = visionText.getText().trim();
        }
        return result;
    }

    private void onRepeatClicked() {
        if (lastSpokenText != null && !lastSpokenText.isEmpty()) {
            Speaker.say(lastSpokenText);
        } else {
            Speaker.say("No text read yet. Tap Read first.");
        }
    }

    private void onStopClicked() {
        Speaker.stop();
    }

    private void postResult(String display, String metrics, String speech, boolean saveAsLastText) {
        runOnUiThread(() -> {
            isProcessing = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            readButton.setEnabled(true);
            resultText.setText(display);
            metricsText.setText(metrics != null ? metrics : "");
            if (saveAsLastText) {
                lastSpokenText = speech;
            }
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
                metricsText.setText("Allow camera access in settings to read text.");
                Speaker.say("Camera permission is needed");
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (cameraController != null) {
            cameraController.unbind();
        }
        if (textRecognizer != null) {
            try {
                textRecognizer.close();
            } catch (Exception ignored) {
            }
        }
        if (workerExecutor != null) {
            workerExecutor.shutdown();
        }
        Speaker.stop();
        super.onDestroy();
    }
}