package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Home screen: one large button per feature. A null screen means that feature is not merged yet. */
public final class HomeActivity extends Activity {
    private static final int BLUE = 0xff2045d4;
    private static final int RED = 0xffc62828;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Help Me See");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);
        list.addView(title);

        addButton(list, "Around me", BLUE, MainActivity.class);
        addButton(list, "Find my item", BLUE, FindItemActivity.class);
        addButton(list, "Read text", BLUE, null);
        addButton(list, "Money", BLUE, null);
        addButton(list, "Faces", BLUE, null);
        addButton(list, "Settings", BLUE, null);
        addButton(list, "SOS", RED, null);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
    }

    private void addButton(LinearLayout list, String label, int color, Class<? extends Activity> screen) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        button.setTextColor(Color.WHITE);
        button.setMinHeight(dp(color == RED ? 96 : 72));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        button.setOnClickListener(view -> {
            if (screen != null) startActivity(new Intent(this, screen));
            else Speaker.say(label + " is coming soon");
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(color == RED ? 28 : 12);
        list.addView(button, params);
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
