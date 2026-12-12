package org.hms.prototype;

import android.content.Context;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.util.Locale;

/** One shared English voice. Call Speaker.init(context) once, then Speaker.say("...") from any screen. */
public final class Speaker {
    public static final String PREFS = "hms_settings";
    public static final String KEY_RATE = "speech_rate";

    private static TextToSpeech tts;
    private static boolean ready;
    private static String pending;
    private static float rate = 1.0f;

    private Speaker() {}

    public static void init(Context context) {
        if (tts != null) return;
        rate = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getFloat(KEY_RATE, 1.0f);
        tts = new TextToSpeech(context.getApplicationContext(), status -> {
            ready = status == TextToSpeech.SUCCESS
                    && tts.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE;
            if (!ready) {
                Log.w("HMS Speaker", "English text-to-speech is not available");
                return;
            }
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            tts.setSpeechRate(rate);
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String id) { VoiceControl.setSpeaking(true); }
                @Override public void onDone(String id) { VoiceControl.setSpeaking(false); }
                @Override public void onStop(String id, boolean interrupted) { VoiceControl.setSpeaking(false); }
                @Override public void onError(String id) { VoiceControl.setSpeaking(false); }
            });
            if (pending != null) {
                say(pending);
                pending = null;
            }
        });
    }

    /** Cuts any sentence still playing and says this one. */
    public static void say(String text) {
        if (!ready) {
            pending = text;
            return;
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hms");
    }

    public static void stop() {
        pending = null;
        if (ready) tts.stop();
    }

    /** 1.0 = normal, 0.5 = slower, 2.0 = faster. Used by the Settings screen. */
    public static void setRate(float newRate) {
        rate = newRate;
        if (ready) tts.setSpeechRate(rate);
    }
}
