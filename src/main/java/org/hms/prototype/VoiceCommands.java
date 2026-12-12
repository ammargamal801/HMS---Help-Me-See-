package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.List;
import java.util.Locale;

/** M2: tap once, say one word, the app opens that screen. Uses Android's own SpeechRecognizer. */
final class VoiceCommands implements RecognitionListener {
    static final int MIC_REQUEST = 301;

    private final Activity activity;
    private SpeechRecognizer recognizer;

    VoiceCommands(Activity activity) {
        this.activity = activity;
    }

    /** Called by the Home button. Asks for the microphone the first time. */
    void listen() {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQUEST);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            Speaker.say("Voice commands are not available on this phone");
            return;
        }
        Speaker.stop(); // the app must not hear its own voice
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(activity);
            recognizer.setRecognitionListener(this);
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        recognizer.startListening(intent);
    }

    void destroy() {
        if (recognizer != null) recognizer.destroy();
        recognizer = null;
    }

    /** First known word in what was heard: help, around, money, who, find, read. Null if none. */
    static String match(List<String> heard) {
        String[][] words = {
                {"help", "help", "sos", "s o s"},   // checked first: safety
                {"around", "around"},
                {"money", "money", "pound", "cash"},
                {"who", "who", "face"},
                {"find", "find"},
                {"read", "read"},
        };
        for (String phrase : heard) {
            String p = phrase.toLowerCase(Locale.US);
            for (String[] w : words) {
                for (int i = 1; i < w.length; i++) {
                    if (p.contains(w[i])) return w[0];
                }
            }
        }
        return null;
    }

    private void run(String command) {
        if (command == null) { Speaker.say("Sorry, say it again"); return; }
        switch (command) {
            case "help":   SosManager.sendSos(activity, null); break;
            case "around": activity.startActivity(new Intent(activity, MainActivity.class)); break;
            case "money":  activity.startActivity(new Intent(activity, MoneyActivity.class)); break;
            case "who":    activity.startActivity(new Intent(activity, WhoIsThisActivity.class)); break;
            case "find":   Speaker.say("Find my item is coming soon"); break;
            case "read":   Speaker.say("Read text is coming soon"); break;
        }
    }

    @Override public void onReadyForSpeech(Bundle params) {
        // short beep so a blind user knows the app is listening
        ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
        activity.getWindow().getDecorView().postDelayed(tone::release, 300);
    }

    @Override public void onResults(Bundle results) {
        run(match(results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                != null ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                : java.util.Collections.emptyList()));
    }

    @Override public void onError(int error) {
        boolean notHeard = error == SpeechRecognizer.ERROR_NO_MATCH
                || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        Speaker.say(notHeard ? "Sorry, say it again" : "Voice command failed, try again");
    }

    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float rmsdB) {}
    @Override public void onBufferReceived(byte[] buffer) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onPartialResults(Bundle partialResults) {}
    @Override public void onEvent(int eventType, Bundle params) {}
}
