package org.hms.prototype;

import android.app.Activity;
import android.os.Bundle;
// import android.graphics.Color;
// import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FacesActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Faces Recognition");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);

        layout.addView(title);

        addButton(
                layout,
                "Add Person",
                "Add person, register a new face",
                AddPersonActivity.class
        );
        addButton(
                layout,
                "Who is this?",
                "Who is this, identify a person in front of you",
                WhoIsThisActivity.class
        );

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        Speaker.say("Faces. Choose Add person or Who is this.");
    }

    private void addButton(
            LinearLayout layout,
            String label,
            String contentDescription,
            Class<? extends Activity> screen
    ) {

        Button button = new Button(this);
        button.setText(label);
        button.setContentDescription(contentDescription);
        UiHelper.stylePrimaryButton(this, button);

        button.setOnClickListener(view -> {
            Intent intent = new Intent(this, screen);
            startActivity(intent);
        });


        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(-1, -2);

        params.topMargin = dp(12);

        layout.addView(button, params);
    }

    private int dp(float size) {
        return Math.round(
                size * getResources().getDisplayMetrics().density
        );
    }
}