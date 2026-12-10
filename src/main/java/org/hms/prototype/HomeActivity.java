package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Home screen: one large button per feature. A null screen means that feature is not merged yet. */
public final class HomeActivity extends Activity {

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

        addButton(list, "Around me", MainActivity.class, false);
        addButton(list, "Find my item", null, false);
        addButton(list, "Read text", null, false);
        addButton(list, "Money", null, false);
        addButton(list, "Faces", FacesActivity.class, false);
        addButton(list, "Settings", null, false);
        addButton(list, "SOS", null, true);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
    }

    private void addButton(LinearLayout list, String label, Class<? extends Activity> screen, boolean danger) {
         Button button = new Button(this);
    button.setText(label);

    if (danger) {
        UiHelper.styleDangerButton(this, button);
    } else {
        UiHelper.stylePrimaryButton(this, button);
    }

    button.setOnClickListener(view -> {
        if (screen != null) {
            startActivity(new Intent(this, screen));
        } else {
            Speaker.say(label + " is coming soon");
        }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(danger? 28 : 12);
        list.addView(button, params);
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
