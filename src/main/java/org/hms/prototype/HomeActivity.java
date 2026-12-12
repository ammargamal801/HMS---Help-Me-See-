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
    private final VoiceCommands voice = new VoiceCommands(this);

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);
        UserLocationSharer.install(this); // B2: share the user's location while the app is open

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Help Me See");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);
        list.addView(title);

        addActionButton(list, "Voice command", BLUE, voice::listen);
        addButton(list, "Around me", BLUE, MainActivity.class);
        addButton(list, "Find my item", BLUE, null);
        addButton(list, "Read text", BLUE, null);
        addButton(list, "Money", BLUE, MoneyActivity.class);
        addButton(list, "Faces", BLUE, FacesActivity.class);
        addButton(list, "Settings", BLUE, SettingsActivity.class);
        addButton(list, "Caregivers", BLUE, UserCaregiversActivity.class);
        addActionButton(list, "SOS", RED, () -> SosManager.sendSos(this, null));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
    }

    private void addButton(LinearLayout list, String label, int color, Class<? extends Activity> screen) {
        addActionButton(list, label, color, () -> {
            if (screen != null) startActivity(new Intent(this, screen));
            else Speaker.say(label + " is coming soon");
        });
    }

    /** Same look as addButton, but runs the given action when pressed (used by SOS). */
    private void addActionButton(LinearLayout list, String label, int color, Runnable onClick) {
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
        button.setOnClickListener(view -> onClick.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(color == RED ? 28 : 12);
        list.addView(button, params);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == VoiceCommands.MIC_REQUEST) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) voice.listen();
            else Speaker.say("Microphone permission is needed for voice commands");
        }
    }

    @Override
    protected void onDestroy() {
        voice.destroy();
        super.onDestroy();
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
