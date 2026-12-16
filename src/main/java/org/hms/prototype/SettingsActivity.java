package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.firebase.auth.FirebaseAuth;

/** Settings: speech speed (saved on the phone) and sign out. Idea from Belal's PR #4. */
public final class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 20);
        list.setPadding(pad, pad, pad, pad);

        TextView title = UiKit.text(this, "Settings", 30, UiKit.INK);
        title.setAccessibilityHeading(true);
        list.addView(title);

        TextView speedTitle = UiKit.text(this, "Speech speed", 22, UiKit.INK);
        speedTitle.setAccessibilityHeading(true);
        list.addView(speedTitle, UiKit.params(this, 24));
        addSpeed(list, "Slower", 0.75f);
        addSpeed(list, "Normal", 1.0f);
        addSpeed(list, "Faster", 1.5f);

        android.widget.Button signOut = UiKit.button(this, "Sign out", UiKit.GREY);
        signOut.setOnClickListener(view -> {
            FirebaseAuth.getInstance().signOut();
            Intent intent = new Intent(this, LoginActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
        });
        list.addView(signOut, UiKit.params(this, 40));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
        Speaker.say("Settings. Choose a speech speed or sign out.");
    }

    private void addSpeed(LinearLayout list, String label, float rate) {
        android.widget.Button button = UiKit.button(this, label, UiKit.BLUE);
        button.setOnClickListener(view -> {
            UiKit.feedback(view);
            getSharedPreferences(Speaker.PREFS, MODE_PRIVATE).edit()
                    .putFloat(Speaker.KEY_RATE, rate).apply();
            Speaker.setRate(rate);
            Speaker.say("Speech speed " + label);
        });
        list.addView(button, UiKit.params(this, 12));
    }
}
