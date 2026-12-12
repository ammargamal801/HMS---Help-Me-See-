package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;

import java.io.IOException;

/** M2: always-on offline voice control (Vosk). Turned on from Home, stays on across screens
 *  until the user says "stop" or "close", or the app leaves the screen (power button, home key). */
final class VoiceControl implements RecognitionListener, Application.ActivityLifecycleCallbacks {
    static final int MIC_REQUEST = 301;
    private static final String TAG = "HMS Voice";
    private static final float RATE = 16000f;
    private static final String GRAMMAR = "[\"help\", \"around\", \"around me\", \"money\", \"who\", "
            + "\"who is this\", \"face\", \"find\", \"read\", \"home\", \"back\", \"go back\", "
            + "\"stop\", \"close\", \"[unk]\"]";
    private static final long HELP_CONFIRM_MS = 5000;

    private static VoiceControl instance;

    private final Application app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable resume = () -> pause(false);
    private Activity current;
    private final java.util.Set<Activity> started = new java.util.HashSet<>();
    private Model model;
    private SpeechService service;
    private boolean on;
    private long helpAskedAt;

    private VoiceControl(Application app) {
        this.app = app;
        app.registerActivityLifecycleCallbacks(this);
    }

    /** Call once in HomeActivity.onCreate, so we always know which screen is in front. */
    static void install(Activity home) {
        if (instance == null) instance = new VoiceControl(home.getApplication());
        instance.current = home;
    }

    /** Home button: turns listening on, or off if it is already on. */
    static void toggle(Activity from) {
        install(from);
        if (instance.on) instance.turnOff("Voice control off");
        else instance.turnOn(from);
    }

    /** Speaker calls this so the app never hears its own voice. Any thread. */
    static void setSpeaking(boolean speaking) {
        VoiceControl v = instance;
        if (v == null) return;
        v.main.post(() -> {
            v.main.removeCallbacks(v.resume);
            if (speaking) v.pause(true);
            else v.main.postDelayed(v.resume, 400);
        });
    }

    private void pause(boolean paused) {
        if (service != null) service.setPause(paused);
    }

    private void turnOn(Activity from) {
        if (from.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            from.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQUEST);
            return;
        }
        on = true;
        if (model != null) { startListening(); return; }
        Speaker.say("Preparing voice control");
        StorageService.unpack(app, "model-en-us", "model",
                m -> { model = m; if (on) startListening(); },
                e -> { Log.e(TAG, "model unpack failed", e); on = false; Speaker.say("Voice control is not available"); });
    }

    private void startListening() {
        try {
            service = new SpeechService(new Recognizer(model, RATE, GRAMMAR), RATE);
            service.startListening(this);
            Speaker.say("Voice control on. Say a command");
        } catch (IOException e) {
            Log.e(TAG, "microphone start failed", e);
            on = false;
            Speaker.say("Voice control is not available");
        }
    }

    private void turnOff(String message) {
        on = false;
        if (service != null) { service.stop(); service.shutdown(); service = null; }
        if (message != null) Speaker.say(message);
    }

    @Override public void onResult(String hypothesis) {
        String text;
        try { text = new JSONObject(hypothesis).optString("text", ""); }
        catch (JSONException e) { return; }
        text = text.replace("[unk]", "").trim();
        if (text.isEmpty()) return;   // noise or unknown words: stay quiet
        Log.i(TAG, "heard: " + text);
        run(text);
    }

    private void run(String text) {
        Activity a = current;
        if (a == null) return;
        if (text.contains("help")) {   // safety first, but needs two "help" to avoid false alarms
            long now = System.currentTimeMillis();
            if (now - helpAskedAt < HELP_CONFIRM_MS) { helpAskedAt = 0; SosManager.sendSos(a, null); }
            else { helpAskedAt = now; Speaker.say("Say help again to send S O S"); }
        } else if (text.contains("stop") || text.contains("close")) {
            turnOff("Voice control off");
        } else if (text.contains("home")) {
            a.startActivity(new Intent(a, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } else if (text.contains("back")) {
            if (a instanceof HomeActivity) Speaker.say("You are on the home screen");
            else a.finish();
        } else if (text.contains("around")) open(a, MainActivity.class);
        else if (text.contains("money")) open(a, MoneyActivity.class);
        else if (text.contains("who") || text.contains("face")) open(a, WhoIsThisActivity.class);
        else if (text.contains("find")) Speaker.say("Find my item is coming soon");
        else if (text.contains("read")) Speaker.say("Read text is coming soon");
    }

    private static void open(Activity from, Class<? extends Activity> screen) {
        if (screen.isInstance(from)) Speaker.say("You are already here");
        else from.startActivity(new Intent(from, screen));
    }

    @Override public void onError(Exception e) {
        Log.e(TAG, "recognizer error", e);
        turnOff("Voice control stopped");
    }

    @Override public void onActivityResumed(Activity a) { current = a; }
    @Override public void onActivityStarted(Activity a) { started.add(a); }
    @Override public void onActivityStopped(Activity a) {
        started.remove(a);   // Login was never added, so it cannot empty the set
        if (started.isEmpty() && on) turnOff(null);   // power button or left the app: mic off
    }

    @Override public void onPartialResult(String hypothesis) {}
    @Override public void onFinalResult(String hypothesis) {}
    @Override public void onTimeout() {}
    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) { if (current == a) current = null; }
}
