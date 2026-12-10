package org.hms.prototype;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class WhoIsThisActivity extends Activity {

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

        // Camera Preview Placeholder
        TextView cameraPreview = new TextView(this);
        cameraPreview.setText(
                "Camera Preview\n\n" +
                "Your camera view will appear here."
        );
        cameraPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        cameraPreview.setTextColor(0xff666666);
        cameraPreview.setGravity(Gravity.CENTER);
        cameraPreview.setBackgroundColor(0xfff0f2f7);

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
        TextView result = new TextView(this);
        result.setText("Recognition result will appear here.");
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        result.setTextColor(0xff122044);
        result.setGravity(Gravity.CENTER);
        result.setPadding(0, dp(24), 0, dp(12));

        layout.addView(result);

        setContentView(layout);
    }
}