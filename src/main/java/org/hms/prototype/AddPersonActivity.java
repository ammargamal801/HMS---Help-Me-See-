package org.hms.prototype;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class AddPersonActivity extends Activity {

    private int dp(float size) {
        return Math.round(
                size * getResources().getDisplayMetrics().density
        );
    }

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(28), dp(24), dp(24));
        layout.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("Add New Person");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(0xff122044);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setAccessibilityHeading(true);

        layout.addView(title);

        TextView description = new TextView(this);
        description.setText(
                "Register a person to help identify them later."
        );
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        description.setTextColor(0xff666666);
        description.setPadding(0, dp(12), 0, dp(28));

        layout.addView(description);

        TextView nameLabel = new TextView(this);
        nameLabel.setText("Person's name");
        nameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameLabel.setTextColor(0xff122044);

        layout.addView(nameLabel);

        EditText nameInput = new EditText(this);
        nameInput.setId(View.generateViewId());
        nameInput.setHint("Enter person's name");
        nameInput.setContentDescription("Person's name");
        nameInput.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME
        );
        nameInput.setSingleLine(true);
        nameInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameLabel.setLabelFor(nameInput.getId());

        layout.addView(nameInput);

        TextView cameraInfo = new TextView(this);
        cameraInfo.setText(
                "Camera capture\n\n" +
                "You will capture clear face images " +
                "to register this person."
        );
        cameraInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        cameraInfo.setTextColor(0xff555555);
        cameraInfo.setGravity(Gravity.CENTER);
        cameraInfo.setPadding(dp(16), dp(30), dp(16), dp(30));

        layout.addView(cameraInfo);

        Button captureButton = new Button(this);
        captureButton.setText("Start Capturing");
        captureButton.setContentDescription("Start capturing 5 face photos to save this person");
        UiHelper.stylePrimaryButton(this, captureButton);

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(-1, -2);

        buttonParams.topMargin = dp(20);
        layout.addView(captureButton, buttonParams);

        captureButton.setOnClickListener(view -> {
            String name = nameInput.getText().toString().trim();

            if (name.isEmpty()) {
                nameInput.setError("Please enter a name");
                nameInput.requestFocus();
                Speaker.say("Please enter a name");
                return;
            }

            Speaker.say("Camera capture will start soon");
        });

        setContentView(layout);
    }
}
