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

//     private static final int BLUE = 0xff2045d4;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Faces Recognition");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);

        layout.addView(title);

        addButton(layout, "Add Person", AddPersonActivity.class);
        addButton(layout, "Who is this?", WhoIsThisActivity.class);

        setContentView(layout);
    }

    private void addButton(LinearLayout layout, String label, Class<? extends Activity> screen) {

        Button button = new Button(this);
        button.setText(label);
        UiHelper.stylePrimaryButton(this, button);
      //   button.setAllCaps(false);
      //   button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
      //   button.setTextColor(Color.WHITE);
      //   button.setMinHeight(dp(72));

      //   GradientDrawable shape = new GradientDrawable();
      //   shape.setColor(BLUE);
      //   shape.setCornerRadius(dp(14));

      //   button.setBackground(shape);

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