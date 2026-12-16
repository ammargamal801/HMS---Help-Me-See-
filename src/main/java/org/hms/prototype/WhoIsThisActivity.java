package org.hms.prototype;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageProxy;
import androidx.camera.view.LifecycleCameraController;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetector;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Identifies registered family members offline using ML Kit face detection,
 * MobileFaceNet embeddings, and local cosine similarity matching.
 */
public final class WhoIsThisActivity extends ComponentActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 100;
    // Tune this threshold during the 3-person x 10-trial evaluation.
    private static final float MATCH_THRESHOLD = 0.60f;
    private static final long ANALYSIS_INTERVAL_MS = 450L;
    private static final long SPEECH_COOLDOWN_MS = 1500L;

    private PreviewView cameraPreview;
    private TextView result;
    private Button flashButton;
    private Button switchCameraButton;
    private LifecycleCameraController cameraController;

    private FaceDetector faceDetector;
    private volatile FaceEmbedder faceEmbedder;
    private volatile boolean closing;
    private FaceStore faceStore;
    private ExecutorService cameraExecutor;

    private volatile long lastAnalysisTimeMs = 0L;
    private volatile boolean forceAnnounce = false;
    private String lastSpokenKey = null;
    private long lastSpokenTimeMs = 0L;

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);

        faceStore = new FaceStore(this);
        faceDetector = FaceCropper.createDetector();
        cameraExecutor = Executors.newSingleThreadExecutor();

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(28), dp(24), dp(24));
        layout.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("Who is this?");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);
        layout.addView(title);

        TextView description = new TextView(this);
        description.setText("Point your camera at a person to identify them.");
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        description.setTextColor(0xff666666);
        description.setPadding(0, dp(12), 0, dp(24));
        layout.addView(description);

        cameraPreview = new PreviewView(this);
        cameraPreview.setContentDescription("Camera preview");
        LinearLayout.LayoutParams previewParams =
                new LinearLayout.LayoutParams(-1, dp(300));
        layout.addView(cameraPreview, previewParams);

        result = new TextView(this);
        result.setText("Waiting for camera...");
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        result.setTextColor(0xff122044);
        result.setGravity(Gravity.CENTER);
        result.setPadding(0, dp(20), 0, dp(12));
        layout.addView(result);

        Button recognizeButton = new Button(this);
        recognizeButton.setText("Who is this?");
        UiHelper.stylePrimaryButton(this, recognizeButton);
        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(-1, -2);
        buttonParams.topMargin = dp(16);
        layout.addView(recognizeButton, buttonParams);

        recognizeButton.setOnClickListener(view -> {
            forceAnnounce = true;
            lastAnalysisTimeMs = 0L;
            Speaker.say("Checking");
        });

        flashButton = UiKit.button(this, "Flash on", UiKit.GREY);
        flashButton.setVisibility(android.view.View.GONE);
        layout.addView(flashButton, UiKit.params(this, 8));
        switchCameraButton = UiKit.button(this, "Switch camera", UiKit.GREY);
        switchCameraButton.setVisibility(android.view.View.GONE);
        layout.addView(switchCameraButton, UiKit.params(this, 8));
        cameraPreview.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        Speaker.say("Who is this. Point the camera at a person you have saved.");
        cameraExecutor.execute(() -> faceEmbedder = new FaceEmbedder(getApplicationContext().getAssets()));

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            Speaker.say("Who is this. Allow camera access to recognize saved faces.");
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
    }

    private void startCamera() {
        try {
            cameraController = new LifecycleCameraController(this);
            cameraController.setCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA);
            cameraPreview.setController(cameraController);
            cameraController.bindToLifecycle(this);
            CameraButtons.connect(this, cameraPreview, cameraController, flashButton,
                    switchCameraButton, () -> true);
            cameraController.setImageAnalysisAnalyzer(
                    cameraExecutor,
                    this::processImageProxy
            );
            result.setText("Camera started. Scanning for faces...");
        } catch (RuntimeException exception) {
            result.setText("Unable to start camera");
            Speaker.say("Unable to start camera");
        }
    }

    // Keep the MediaImage valid until the detector callback closes its ImageProxy.
    @androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
    private void processImageProxy(ImageProxy imageProxy) {
        if (closing || imageProxy.getImage() == null) {
            imageProxy.close();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (!forceAnnounce && (now - lastAnalysisTimeMs < ANALYSIS_INTERVAL_MS)) {
            imageProxy.close();
            return;
        }
        lastAnalysisTimeMs = now;

        try {
            InputImage inputImage = InputImage.fromMediaImage(
                    imageProxy.getImage(),
                    imageProxy.getImageInfo().getRotationDegrees()
            );

            FaceCropper.detect(faceDetector, inputImage, imageProxy, cameraExecutor,
                    () -> closing, faces -> handleDetectedFaces(imageProxy, faces),
                    () -> updateUi("Could not detect a face", "FACE_ERROR", "Could not detect a face"));
        } catch (RuntimeException exception) {
            imageProxy.close();
            updateUi("Could not detect a face", "FACE_ERROR", "Could not detect a face");
        }
    }

    private void handleDetectedFaces(ImageProxy imageProxy, List<Face> faces) {
        Face face = FaceCropper.pickLargestFace(faces);
        if (face == null) {
            updateUi("No face found", "NO_FACE", "No face found");
            return;
        }

        if (!faceEmbedder.isModelAvailable()) {
            updateUi(
                    "Face detected (model " + FaceEmbedder.MODEL_ASSET_NAME + " not installed)",
                    "NO_MODEL",
                    "Face detected, model is not installed yet"
            );
            return;
        }

        if (faceStore.isEmpty()) {
            updateUi("Unknown person (no saved faces yet)", "UNKNOWN", "Unknown person");
            return;
        }

        Bitmap upright = null;
        Bitmap cropped = null;
        try {
            upright = FaceCropper.imageProxyToUprightBitmap(imageProxy);
            cropped = FaceCropper.cropFace(upright, face.getBoundingBox());
            if (cropped == null) {
                return;
            }
            float[] embedding = faceEmbedder.getEmbedding(cropped);
            FaceStore.MatchResult match = faceStore.findBestMatch(embedding, MATCH_THRESHOLD);

            String scoreText = String.format(Locale.US, " (%.2f)", match.similarity);
            if (match.matched) {
                updateUi(
                        match.name + " is in front of you" + scoreText,
                        "PERSON:" + match.name,
                        match.name + " is in front of you"
                );
            } else {
                updateUi(
                        "Unknown person" + scoreText,
                        "UNKNOWN",
                        "Unknown person"
                );
            }
        } catch (Exception exception) {
            updateUi("Could not recognize the face", "FACE_ERROR", "Could not recognize the face");
        } finally {
            if (cropped != null && !cropped.isRecycled()) {
                cropped.recycle();
            }
            if (upright != null && !upright.isRecycled()) {
                upright.recycle();
            }
        }
    }

    private void updateUi(String displayText, String speechKey, String speechText) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            result.setText(displayText);

            if (speechKey == null || speechText == null) {
                return;
            }

            long now = SystemClock.elapsedRealtime();
            boolean changed = !speechKey.equals(lastSpokenKey);
            boolean cooldownElapsed = (now - lastSpokenTimeMs) >= SPEECH_COOLDOWN_MS;
            if (forceAnnounce || (changed && cooldownElapsed) || lastSpokenKey == null) {
                forceAnnounce = false;
                lastSpokenKey = speechKey;
                lastSpokenTimeMs = now;
                Speaker.say(speechText);
            }
        });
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
                result.setText("Camera permission is needed.");
                Speaker.say("Camera permission is needed");
            }
        }
    }

    @Override
    protected void onDestroy() {
        closing = true;
        if (cameraController != null) {
            cameraController.clearImageAnalysisAnalyzer();
            cameraController.unbind();
        }
        if (cameraExecutor != null) {
            cameraExecutor.execute(() -> {
                if (faceDetector != null) faceDetector.close();
                if (faceEmbedder != null) {
                    try {
                        faceEmbedder.close();
                    } catch (Exception ignored) {
                    }
                }
            });
            cameraExecutor.shutdown();
        }
        Speaker.stop();
        super.onDestroy();
    }
}