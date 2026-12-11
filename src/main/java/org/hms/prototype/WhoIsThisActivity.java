package org.hms.prototype;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.graphics.Color;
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
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.speech.tts.TextToSpeech;
import java.util.Locale;

public final class WhoIsThisActivity extends ComponentActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 100;

    private PreviewView cameraPreview;
    private TextView result;
    private LifecycleCameraController cameraController;

    private FaceDetector faceDetector;
    private ExecutorService cameraExecutor;

    private TextToSpeech textToSpeech;
    private boolean isTtsReady = false;
    private boolean lastDetectionState = false;
    private boolean hasDetectedInitialState = false;
    private String pendingSpeech = null;

    private int dp(float size) {
        return Math.round(
                size * getResources().getDisplayMetrics().density
        );
    }

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);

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
        description.setText(
                "Point your camera at a person to detect their face."
        );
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
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        result.setTextColor(0xff122044);
        result.setGravity(Gravity.CENTER);
        result.setPadding(0, dp(20), 0, dp(12));

        layout.addView(result);

        Button recognizeButton = new Button(this);
        recognizeButton.setText("Start Recognition");

        UiHelper.stylePrimaryButton(this, recognizeButton);

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(-1, -2);

        buttonParams.topMargin = dp(16);

        layout.addView(recognizeButton, buttonParams);

        recognizeButton.setOnClickListener(view -> {
            Speaker.say("Face detection is running");
        });

        setContentView(layout);

        initializeFaceDetector();
        initializeTextToSpeech();

        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED) {

            startCamera();

        } else {

            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
    }

    private void initializeFaceDetector() {

        FaceDetectorOptions options =
                new FaceDetectorOptions.Builder()
                        .setPerformanceMode(
                                FaceDetectorOptions.PERFORMANCE_MODE_FAST
                        )
                        .build();

        faceDetector = FaceDetection.getClient(options);

        cameraExecutor = Executors.newSingleThreadExecutor();
    }

    private void startCamera() {

        try {

            cameraController = new LifecycleCameraController(this);

            cameraController.setCameraSelector(
                    CameraSelector.DEFAULT_BACK_CAMERA
            );

            cameraPreview.setController(cameraController);

            cameraController.bindToLifecycle(this);

            cameraController.setImageAnalysisAnalyzer(
                    cameraExecutor,
                    this::processImageProxy
            );

            result.setText("Camera started. Scanning for faces...");

        } catch (RuntimeException exception) {

            result.setText("Unable to start camera: "
                    + exception.getMessage());
        }
    }

private void initializeTextToSpeech() {

    textToSpeech = new TextToSpeech(this, status -> {

        if (status == TextToSpeech.SUCCESS) {

            int languageResult =
                    textToSpeech.setLanguage(Locale.US);

            isTtsReady =
                    languageResult != TextToSpeech.LANG_MISSING_DATA
                    && languageResult != TextToSpeech.LANG_NOT_SUPPORTED;

                    // Check if there is a pending message
            if (isTtsReady && pendingSpeech != null) {

                String message = pendingSpeech;

                pendingSpeech = null;

                speak(message);
            }
        }
    });
}

private void speak(String message) {

    if (!isTtsReady || textToSpeech == null) {
        pendingSpeech = message;

        return;
    }

        textToSpeech.speak(
                message,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "HMS_SPEECH"
        );
}

    private void processImageProxy(ImageProxy imageProxy) {

        if (imageProxy.getImage() == null) {
            imageProxy.close();
            return;
        }

        try {

            InputImage inputImage = InputImage.fromMediaImage(
                    imageProxy.getImage(),
                    imageProxy.getImageInfo().getRotationDegrees()
            );

            faceDetector.process(inputImage)

                    .addOnSuccessListener(faces -> {
                        if (faces.isEmpty()) {
                            result.setText("No face detected");
                        if (!hasDetectedInitialState || lastDetectionState) {
            speak("No person in front of you");
            lastDetectionState = false;
            hasDetectedInitialState = true;
        }
                } else {
                    result.setText(faces.size() + " face(s) detected");

                    if (!lastDetectionState || !lastDetectionState) {
            speak("There is a person in front of you");
            lastDetectionState = true;
            hasDetectedInitialState = true;
        }
    }
})

                    .addOnFailureListener(
                            ContextCompat.getMainExecutor(this),
                            exception -> {

                                if (!isFinishing() && !isDestroyed()) {
                                    result.setText(
                                            "Face detection failed: "
                                                    + exception.getMessage()
                                    );
                                }
                            }
                    )

                    .addOnCompleteListener(task ->
                            imageProxy.close()
                    );

        } catch (Exception exception) {

            imageProxy.close();

            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    result.setText(
                            "Image processing error: "
                                    + exception.getMessage()
                    );
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {

        super.onRequestPermissionsResult(
                requestCode, permissions, grantResults
        );

        if (requestCode == CAMERA_PERMISSION_REQUEST) {

            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {

                startCamera();

            } else {

                result.setText(
                        "Camera permission is needed."
                );
            }
        }
    }

    @Override
    protected void onDestroy() {

        if (cameraController != null) {
            cameraController.clearImageAnalysisAnalyzer();
            cameraController.unbind();
        }

        if (cameraExecutor != null) {
            cameraExecutor.shutdown();
        }

        if (faceDetector != null) {
            faceDetector.close();
        }

        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }

        super.onDestroy();
    }
}