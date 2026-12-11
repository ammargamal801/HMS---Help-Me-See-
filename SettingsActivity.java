package com.example.myapplication; // غيّر ده لاسم الباكيدج بتاع مشروعك

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
//import com.google.firebase.auth.FirebaseAuth;

public class SettingsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "AppPrefs";
    private static final String KEY_SPEECH_SPEED = "speech_speed";

    private TextView tvSpeedLabel, tvLinkCode;
    private SeekBar seekBarSpeed;
    private Button btnLogout;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        tvSpeedLabel = findViewById(R.id.tvSpeedLabel);
        seekBarSpeed = findViewById(R.id.seekBarSpeed);
        tvLinkCode = findViewById(R.id.tvLinkCode);
        btnLogout = findViewById(R.id.btnLogout);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        // 1. تحميل السرعة المحفوظة (الافتراضي 100%)
        int savedSpeed = prefs.getInt(KEY_SPEECH_SPEED, 100);
        seekBarSpeed.setProgress(savedSpeed - 50);
        updateSpeedUI(savedSpeed);

        // 2. متابعة حركة الـ SeekBar
        seekBarSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int speedPercent = progress + 50; // من 50 إلى 200
                updateSpeedUI(speedPercent);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int speedPercent = seekBar.getProgress() + 50;

                // حفظ السرعة في SharedPreferences
                prefs.edit().putInt(KEY_SPEECH_SPEED, speedPercent).apply();

                // تحويل النسبة لـ float (100% -> 1.0f) لو Speaker.setRate بتاخد float
                float rate = speedPercent / 100.0f;
                //Speaker.setRate(rate);

                // نطق جملة تأكيد (تأكد من اسم دالة النطق في كلاس Speaker عندكم)
                //Speaker.speak("Speed changed");
            }
        });

        // 3. عرض كود الربط (اسأل منة أمين وسلمى بتجيبوه منين)
        String linkCode = "123456"; // مؤقتاً لحد ما تاخد الكود الحقيقي منهم
        tvLinkCode.setText(linkCode);
        // فصل الأرقام بمسافات في contentDescription بيخلي TalkBack ينطقها رقم رقم بوضوح
        tvLinkCode.setContentDescription("Your link code is " + linkCode.replace("", " ").trim());

        // 4. زرار تسجيل الخروج
        btnLogout.setOnClickListener(v -> {
            //FirebaseAuth.getInstance().signOut();

            // غيّر LoginActivity.class لاسم شاشة الدخول عندكم
           // Intent intent = new Intent(SettingsActivity.this, LoginActivity.class);
            //intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
           // startActivity(intent);
            //finish();
        });
    }

    private void updateSpeedUI(int speedPercent) {
        tvSpeedLabel.setText("Speech Speed: " + speedPercent + "%");
        tvSpeedLabel.setContentDescription("Speech speed is " + speedPercent + " percent");
        seekBarSpeed.setContentDescription("Speech speed slider, current value " + speedPercent + " percent");
    }
}