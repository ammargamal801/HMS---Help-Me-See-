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
import androidx.camera.view.LifecycleCameraController;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

public final class WhoIsThisActivity extends ComponentActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 100;

    private PreviewView cameraPreview;
    private TextView result;
    private LifecycleCameraController cameraController;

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

        // Title
        TextView title = new TextView(this);
        title.setText("Who is this?");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);

        layout.addView(title);

        // Description
        TextView description = new TextView(this);
        description.setText(
                "Point your camera at a person to identify them."
        );
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        description.setTextColor(0xff666666);
        description.setPadding(0, dp(12), 0, dp(24));

        layout.addView(description);

        // Camera Preview
        cameraPreview = new PreviewView(this);
        cameraPreview.setContentDescription("Camera preview");

        LinearLayout.LayoutParams previewParams =
                new LinearLayout.LayoutParams(-1, dp(300));

        layout.addView(cameraPreview, previewParams);

        // Recognition Button
        Button recognizeButton = new Button(this);
        recognizeButton.setText("Start Recognition");

        UiHelper.stylePrimaryButton(this, recognizeButton);

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(-1, -2);

        buttonParams.topMargin = dp(24);

        layout.addView(recognizeButton, buttonParams);

        recognizeButton.setOnClickListener(view -> {
            Speaker.say("Face recognition will start soon");
        });

        // Result
        result = new TextView(this);
        result.setText("Recognition result will appear here.");
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        result.setTextColor(0xff122044);
        result.setGravity(Gravity.CENTER);
        result.setPadding(0, dp(24), 0, dp(12));

        layout.addView(result);

        setContentView(layout);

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
            cameraController.setCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA);
            cameraPreview.setController(cameraController);
            cameraController.bindToLifecycle(this);
        } catch (RuntimeException exception) {
            result.setText("Unable to start the camera preview.");
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                result.setText("Camera permission is needed to show the preview.");
            }
        }
    }
}
