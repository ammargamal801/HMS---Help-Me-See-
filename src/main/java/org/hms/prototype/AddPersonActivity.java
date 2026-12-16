package org.hms.prototype;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Registers a family member by capturing 5 face photos, computing embeddings locally,
 * and saving them on-device in private storage.
 */
public final class AddPersonActivity extends ComponentActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 101;
    private static final int REQUIRED_PHOTOS = 5;
    private static final long CAPTURE_INTERVAL_MS = 800L;
    private static final long NO_FACE_SPEECH_COOLDOWN_MS = 2500L;

    private PreviewView cameraPreview;
    private EditText nameInput;
    private TextView statusText;
    private Button captureButton;
    private Button switchCameraButton;

    private LifecycleCameraController cameraController;
    private FaceDetector faceDetector;
    private volatile FaceEmbedder faceEmbedder;
    private volatile boolean closing;
    private FaceStore faceStore;
    private ExecutorService cameraExecutor;

    private final List<float[]> capturedEmbeddings = new ArrayList<>();
    private volatile boolean isCapturing = false;
    private volatile String capturingName = "";
    private volatile long lastCaptureTimeMs = 0L;
    private volatile long lastNoFaceSpeechTimeMs = 0L;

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
        layout.setPadding(dp(24), dp(24), dp(24), dp(24));
        layout.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("Add New Person");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(0xff122044);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setAccessibilityHeading(true);
        layout.addView(title);

        TextView description = new TextView(this);
        description.setText("Enter a name, then capture 5 clear face photos.");
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        description.setTextColor(0xff666666);
        description.setPadding(0, dp(8), 0, dp(16));
        layout.addView(description);

        TextView nameLabel = new TextView(this);
        nameLabel.setText("Person's name");
        nameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameLabel.setTextColor(0xff122044);
        layout.addView(nameLabel);

        nameInput = new EditText(this);
        nameInput.setId(View.generateViewId());
        nameInput.setHint("Enter person's name");
        nameInput.setContentDescription("Person's name");
        nameInput.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME
        );
        nameInput.setSingleLine(true);
        nameInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        nameLabel.setLabelFor(nameInput.getId());
        layout.addView(nameInput);

        cameraPreview = new PreviewView(this);
        cameraPreview.setContentDescription("Camera preview");
        LinearLayout.LayoutParams previewParams =
                new LinearLayout.LayoutParams(-1, dp(260));
        previewParams.topMargin = dp(16);
        layout.addView(cameraPreview, previewParams);

        statusText = new TextView(this);
        statusText.setText("Loading face model...");
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusText.setTextColor(0xff122044);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(16), 0, dp(8));
        layout.addView(statusText);

        captureButton = new Button(this);
        captureButton.setText("Start Capturing");
        VoiceControl.commandsChanged();
        UiHelper.stylePrimaryButton(this, captureButton);
        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(-1, -2);
        buttonParams.topMargin = dp(12);
        layout.addView(captureButton, buttonParams);
        switchCameraButton = UiKit.button(this, "Switch camera", UiKit.GREY);
        switchCameraButton.setVisibility(View.GONE);
        layout.addView(switchCameraButton, UiKit.params(this, 8));
        cameraPreview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        captureButton.setOnClickListener(view -> onCaptureButtonClicked());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        Speaker.say("Add person. Enter a name, then choose Start capturing.");
        cameraExecutor.execute(() -> {
            faceEmbedder = new FaceEmbedder(getApplicationContext().getAssets());
            String status = initialStatusMessage();
            runOnUiThread(() -> {
                if (!closing && "Loading face model...".contentEquals(statusText.getText())) {
                    statusText.setText(status);
                    if (!faceEmbedder.isModelAvailable()) Speaker.say(status);
                }
            });
        });

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            Speaker.say("Add person. Allow camera access to save face samples on this phone.");
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
    }

    private String initialStatusMessage() {
        int count = faceStore.getSavedCount();
        if (!faceEmbedder.isModelAvailable()) {
            return "Face model unavailable.";
        }
        return count == 0
                ? "Ready to register a person."
                : "Saved people: " + count + ". Ready to add another.";
    }

    private void onCaptureButtonClicked() {
        if (isCapturing) {
            stopCapturing("Capture cancelled.");
            Speaker.say("Capture cancelled");
            return;
        }

        String name = nameInput.getText().toString().trim();
        if (name.isEmpty()) {
            nameInput.setError("Please enter a name");
            nameInput.requestFocus();
            Speaker.say("Please enter a name");
            return;
        }

        if (faceEmbedder == null) {
            Speaker.say("Loading the face model. Try again shortly.");
            return;
        }
        if (!faceEmbedder.isModelAvailable()) {
            statusText.setText(
                    "Model " + FaceEmbedder.MODEL_ASSET_NAME + " is missing in assets."
            );
            Speaker.say("Face model is not installed yet");
            return;
        }

        hideKeyboard();
        synchronized (capturedEmbeddings) {
            capturedEmbeddings.clear();
        }
        capturingName = name;
        lastCaptureTimeMs = 0L;
        lastNoFaceSpeechTimeMs = 0L;
        isCapturing = true;

        captureButton.setText("Cancel Capturing");
        VoiceControl.commandsChanged();
        statusText.setText("Look at the camera. Capturing 0 of " + REQUIRED_PHOTOS + "...");
        Speaker.say("Look at the camera. Capturing 5 photos for " + name);
    }

    private void stopCapturing(String message) {
        isCapturing = false;
        captureButton.setText("Start Capturing");
        VoiceControl.commandsChanged();
        statusText.setText(message);
    }

    private void hideKeyboard() {
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && getCurrentFocus() != null) {
            imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        }
    }

    private void startCamera() {
        try {
            cameraController = new LifecycleCameraController(this);
            cameraController.setCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA);
            cameraPreview.setController(cameraController);
            cameraController.bindToLifecycle(this);
            CameraButtons.connect(this, cameraPreview, cameraController, null,
                    switchCameraButton, () -> !isCapturing);
            cameraController.setImageAnalysisAnalyzer(
                    cameraExecutor,
                    this::processImageProxy
            );
        } catch (RuntimeException exception) {
            statusText.setText("Unable to start camera");
            Speaker.say("Unable to start camera");
        }
    }

    // Keep the MediaImage valid until the detector callback closes its ImageProxy.
    @androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
    private void processImageProxy(ImageProxy imageProxy) {
        if (closing || !isCapturing || imageProxy.getImage() == null) {
            imageProxy.close();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastCaptureTimeMs < CAPTURE_INTERVAL_MS) {
            imageProxy.close();
            return;
        }

        try {
            InputImage inputImage = InputImage.fromMediaImage(
                    imageProxy.getImage(),
                    imageProxy.getImageInfo().getRotationDegrees()
            );

            FaceCropper.detect(faceDetector, inputImage, imageProxy, cameraExecutor,
                    () -> closing, faces -> handleDetectedFaces(imageProxy, faces),
                    () -> postStatus("Could not detect a face. Try again."));
        } catch (RuntimeException exception) {
            imageProxy.close();
            postStatus("Could not detect a face. Try again.");
        }
    }

    private void handleDetectedFaces(ImageProxy imageProxy, List<Face> faces) {
        if (!isCapturing) {
            return;
        }

        Face face = FaceCropper.pickLargestFace(faces);
        if (face == null) {
            long now = SystemClock.elapsedRealtime();
            boolean shouldSpeak = now - lastNoFaceSpeechTimeMs >= NO_FACE_SPEECH_COOLDOWN_MS;
            if (shouldSpeak) {
                lastNoFaceSpeechTimeMs = now;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !isCapturing) {
                    return;
                }
                statusText.setText("No face found. Point the camera at the person.");
                if (shouldSpeak) {
                    Speaker.say("No face found");
                }
            });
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
            if (embedding == null) {
                return;
            }

            lastCaptureTimeMs = SystemClock.elapsedRealtime();
            final int currentCount;
            final List<float[]> completedBatch;
            synchronized (capturedEmbeddings) {
                if (!isCapturing || capturedEmbeddings.size() >= REQUIRED_PHOTOS) {
                    return;
                }
                capturedEmbeddings.add(embedding);
                currentCount = capturedEmbeddings.size();
                completedBatch = currentCount == REQUIRED_PHOTOS
                        ? new ArrayList<>(capturedEmbeddings)
                        : null;
            }

            if (completedBatch != null) {
                String personName = capturingName;
                faceStore.savePerson(personName, completedBatch);
                int totalPeople = faceStore.getSavedCount();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    nameInput.setText("");
                    stopCapturing("Saved " + personName + ". Total saved people: " + totalPeople);
                    Speaker.say(personName + " saved");
                });
            } else {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !isCapturing) {
                        return;
                    }
                    statusText.setText("Captured " + currentCount + " of " + REQUIRED_PHOTOS);
                    Speaker.say("Photo " + currentCount + " of " + REQUIRED_PHOTOS);
                });
            }
        } catch (Exception exception) {
            runOnUiThread(() -> {
                if (closing || !isCapturing) return;
                stopCapturing("Could not save the face. Try capturing again.");
                Speaker.say("Could not save the face. Try capturing again.");
            });
        } finally {
            if (cropped != null && !cropped.isRecycled()) {
                cropped.recycle();
            }
            if (upright != null && !upright.isRecycled()) {
                upright.recycle();
            }
        }
    }

    private void postStatus(String message) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                statusText.setText(message);
                Speaker.say(message);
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
                statusText.setText("Camera permission is needed.");
                Speaker.say("Camera permission is needed");
            }
        }
    }

    @Override
    protected void onDestroy() {
        closing = true;
        isCapturing = false;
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
