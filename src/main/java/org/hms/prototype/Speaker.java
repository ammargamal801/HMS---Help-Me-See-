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
    private static Runnable pendingStart;
    private static int nextId;
    private static String currentId;
    private static Runnable currentStart;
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
                @Override public void onStart(String id) { speechStarted(id); }
                @Override public void onDone(String id) { speechEnded(id); }
                @Override public void onStop(String id, boolean interrupted) { speechEnded(id); }
                @Override public void onError(String id) { speechEnded(id); }
            });
            if (pending != null) {
                say(pending, pendingStart);
                pending = null;
                pendingStart = null;
            }
        });
    }

    /** Cuts any sentence still playing and says this one. */
    public static void say(String text) {
        say(text, null);
    }

    static synchronized void say(String text, Runnable onStart) {
        if (!ready) {
            pending = text;
            pendingStart = onStart;
            return;
        }
        currentId = "hms-" + ++nextId;
        currentStart = onStart;
        VoiceControl.setSpeaking(true);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, currentId) == TextToSpeech.ERROR) {
            speechEnded(currentId);
        }
    }

    /** Says an Arabic sentence with the same engine; English if no Arabic voice is installed. */
    static synchronized void sayArabic(String arabic, String englishFallback) {
        if (!ready) {
            say(englishFallback);
            return;
        }
        boolean available = tts.setLanguage(new Locale("ar")) >= TextToSpeech.LANG_AVAILABLE;
        if (!available) {
            Log.w("HMS Speaker", "Arabic voice is not installed");
            tts.setLanguage(Locale.US);
        }
        say(available ? arabic : englishFallback);
        // The queued sentence keeps its voice; everything after it is English again.
        if (available) tts.setLanguage(Locale.US);
    }

    private static synchronized void speechStarted(String id) {
        if (id.equals(currentId) && currentStart != null) currentStart.run();
    }

    private static synchronized void speechEnded(String id) {
        if (id != null && id.equals(currentId)) {
            currentId = null;
            currentStart = null;
            VoiceControl.setSpeaking(false);
        }
    }

    public static synchronized void stop() {
        pending = null;
        pendingStart = null;
        speechEnded(currentId);
        if (ready) tts.stop();
    }

    /** 1.0 = normal, 0.5 = slower, 2.0 = faster. Used by the Settings screen. */
    public static void setRate(float newRate) {
        rate = newRate;
        if (ready) tts.setSpeechRate(rate);
    }
}
