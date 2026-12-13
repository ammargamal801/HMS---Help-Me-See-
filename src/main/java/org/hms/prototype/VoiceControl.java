package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** M2: always-on offline voice control (Vosk). Turned on from Home, stays on across screens
 *  until the user says "stop" or "close", or the app leaves the screen (power button, home key). */
final class VoiceControl implements RecognitionListener, Application.ActivityLifecycleCallbacks {
    static final int MIC_REQUEST = 301;
    private static final String TAG = "HMS Voice";
    private static final float RATE = 16000f;
    private static final String[] FIXED = {"help", "around", "around me", "money", "who", "who is this",
            "face", "faces", "settings", "caregivers", "find", "read", "home", "back", "go back", "stop", "close"};
    private static final long HELP_CONFIRM_MS = 5000;

    private static VoiceControl instance;

    private final Application app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable resume = () -> pause(false);
    private WeakReference<Activity> current = new WeakReference<>(null);
    private WeakReference<AlertDialog> dialog = new WeakReference<>(null);
    private String listeningGrammar;
    private final Set<Activity> started = Collections.newSetFromMap(new WeakHashMap<>());
    private Model model;
    private SpeechService service;
    private boolean on;
    private long helpAskedAt;
    private boolean speaking;
    private final Runnable refresh = () -> { if (on && model != null) startListening(false); };
    private static final long IDLE_OFF_MS = 5 * 60_000L;
    private boolean loading;
    private final Runnable idleOff = () -> {
        if (on) turnOff("Voice control off after 5 minutes without commands");
    };

    private VoiceControl(Application app) {
        this.app = app;
        app.registerActivityLifecycleCallbacks(this);
    }

    /** Call once in HomeActivity.onCreate, so we always know which screen is in front. */
    static void install(Activity home) {
        if (instance == null) {
            instance = new VoiceControl(home.getApplication());
            instance.loadModel();
        }
        instance.current = new WeakReference<>(home);
    }

    /** Loads the model in the background as soon as Home opens, so the first tap is fast. */
    private void loadModel() {
        if (model != null || loading) return;
        loading = true;
        long t0 = android.os.SystemClock.elapsedRealtime();
        StorageService.unpack(app, "model-en-us", "model",
                m -> {
                    loading = false;
                    model = m;
                    Log.i(TAG, "model ready in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
                    if (on) startListening(true);
                },
                e -> {
                    loading = false;
                    Log.e(TAG, "model unpack failed", e);
                    if (on) { on = false; Speaker.say("Voice control is not available"); }
                });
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
            v.speaking = speaking;
            v.main.removeCallbacks(v.resume);
            if (speaking) v.pause(true);
            else v.main.postDelayed(v.resume, 400);
        });
    }

    static void commandsChanged() {
        VoiceControl voice = instance;
        if (voice == null || !voice.on) return;
        voice.main.removeCallbacks(voice.refresh);
        voice.main.postDelayed(voice.refresh, 300);
    }

    static void trackDialog(Activity owner, AlertDialog dialog) {
        VoiceControl voice = instance;
        if (voice == null || voice.current.get() != owner) return;
        voice.dialog = new WeakReference<>(dialog);
        dialog.setOnDismissListener(ignored -> {
            if (voice.dialog.get() == dialog) voice.dialog.clear();
            commandsChanged();
        });
        commandsChanged();
    }

    private void pause(boolean paused) {
        if (service != null) service.setPause(paused);
    }

    private void turnOn(Activity from) {
        if (from.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Speaker.say("Allow microphone access to use voice commands.");
            from.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQUEST);
            return;
        }
        on = true;
        if (model != null) { startListening(true); return; }
        Speaker.say("Preparing voice control");
        loadModel();   // starts listening by itself when the model is ready
    }

    private void keepAwake(boolean awake) {
        Activity a = current.get();
        if (a == null) return;
        if (awake) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void restartIdleTimer() {
        main.removeCallbacks(idleOff);
        main.postDelayed(idleOff, IDLE_OFF_MS);
    }

    private void startListening(boolean announce) {
        try {
            String grammar = grammarFor(current.get());
            if (!announce && service != null && grammar.equals(listeningGrammar)) {
                keepAwake(true);
                return;
            }
            if (service != null) { service.stop(); service.shutdown(); service = null; }
            service = new SpeechService(new Recognizer(model, RATE, grammar), RATE);
            listeningGrammar = grammar;
            service.startListening(this);
            if (speaking) service.setPause(true);
            if (announce) Speaker.say("Voice control on. Say a command");
            keepAwake(true);
            restartIdleTimer();
        } catch (IOException e) {
            Log.e(TAG, "microphone start failed", e);
            on = false;
            Speaker.say("Voice control is not available");
        }
    }

    private void turnOff(String message) {
        on = false;
        keepAwake(false);
        main.removeCallbacks(idleOff);
        if (service != null) { service.stop(); service.shutdown(); service = null; }
        if (message != null) Speaker.say(message);
    }

    @Override public void onResult(String hypothesis) {
        String text;
        try { text = new JSONObject(hypothesis).optString("text", ""); }
        catch (JSONException e) { return; }
        text = text.replace("[unk]", "").trim();
        if (text.isEmpty()) return;   // noise or unknown words: stay quiet
        restartIdleTimer();
        run(text);
    }

    private void run(String text) {
        Activity a = current.get();
        if (a == null) return;
        AlertDialog visibleDialog = dialog.get();
        if (text.contains("help")) {   // safety first, but needs two "help" to avoid false alarms
            long now = System.currentTimeMillis();
            if (now - helpAskedAt < HELP_CONFIRM_MS) { helpAskedAt = 0; SosManager.sendSos(a, null); }
            else { helpAskedAt = now; Speaker.say("Say help again to send S O S"); }
        } else if (clickButton(a, text)) {
            commandsChanged();
        } else if (text.equals("stop") || text.equals("close")) {
            turnOff("Voice control off");
        } else if (visibleDialog != null && visibleDialog.isShowing()) {
            if (text.equals("back")) visibleDialog.dismiss();
        } else if (a instanceof LoginActivity || a instanceof SignUpActivity) {
            if (text.equals("back")) a.finish();
        } else if (text.equals("home")) {
            a.startActivity(new Intent(a, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } else if (text.contains("back")) {
            if (a instanceof HomeActivity) Speaker.say("You are on the home screen");
            else a.finish();
        } else if (text.contains("around")) open(a, MainActivity.class);
        else if (text.contains("money")) open(a, MoneyActivity.class);
        else if (text.contains("settings")) open(a, SettingsActivity.class);
        else if (text.contains("caregivers")) open(a, UserCaregiversActivity.class);
        else if (text.contains("faces")) open(a, FacesActivity.class);   // before "face"
        else if (text.contains("who") || text.contains("face")) open(a, WhoIsThisActivity.class);
        else if (text.contains("find")) open(a, FindItemActivity.class);
        else if (text.contains("read")) open(a, ReadTextActivity.class);
    }

    private static boolean clickButton(Activity a, String text) {
        for (android.view.View b : buttons(a)) {
            if (label(b).equals(text)) { b.performClick(); return true; }
        }
        return false;
    }

    /** Every visible, enabled button with a name on this screen. New buttons are picked up automatically. */
    private static java.util.List<android.view.View> buttons(Activity a) {
        java.util.List<android.view.View> out = new java.util.ArrayList<>();
        if (a != null) {
            AlertDialog visible = instance == null ? null : instance.dialog.get();
            android.view.Window window = visible != null && visible.isShowing()
                    ? visible.getWindow() : a.getWindow();
            if (window != null) collect(window.getDecorView(), out);
        }
        return out;
    }

    private static void collect(android.view.View v, java.util.List<android.view.View> out) {
        if (!v.isShown()) return;
        boolean button = v instanceof android.widget.Button || v instanceof android.widget.ImageButton;
        if (button && v.isClickable() && v.isEnabled()) {
            String name = label(v);
            if (!name.isEmpty() && !name.equals("sos")) out.add(v);
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    /** Visible text first (what the user sees), else the TalkBack description. Lowercase letters only. */
    private static String label(android.view.View v) {
        CharSequence s = v instanceof android.widget.TextView ? ((android.widget.TextView) v).getText() : null;
        if (s == null || s.length() == 0) s = v.getContentDescription();
        if (s == null) return "";
        return s.toString().toLowerCase(java.util.Locale.US)
                .replaceAll("[^a-z ]", " ").replaceAll(" +", " ").trim();
    }

    private static String grammarFor(Activity a) {
        java.util.Set<String> phrases = new java.util.LinkedHashSet<>(java.util.Arrays.asList(FIXED));
        for (android.view.View b : buttons(a)) phrases.add(label(b));
        org.json.JSONArray g = new org.json.JSONArray();
        for (String p : phrases) g.put(p);
        g.put("[unk]");
        return g.toString();
    }

    private static void open(Activity from, Class<? extends Activity> screen) {
        if (screen.isInstance(from)) Speaker.say("You are already here");
        else from.startActivity(new Intent(from, screen));
    }

    @Override public void onError(Exception e) {
        Log.e(TAG, "recognizer error", e);
        turnOff("Voice control stopped");
    }

    @Override public void onActivityResumed(Activity a) {
        current = new WeakReference<>(a);
        AlertDialog visible = dialog.get();
        if (visible != null && !visible.isShowing()) dialog.clear();
        main.removeCallbacks(refresh);
        main.postDelayed(refresh, 300);   // rebuild the word list once this screen's buttons are laid out
    }
    @Override public void onActivityStarted(Activity a) { started.add(a); }
    @Override public void onActivityStopped(Activity a) {
        started.remove(a);   // Login was never added, so it cannot empty the set
        if (started.isEmpty() && on) turnOff(null);   // power button or left the app: mic off
    }

    @Override public void onPartialResult(String hypothesis) {}
    @Override public void onFinalResult(String hypothesis) {}
    @Override public void onTimeout() {}
    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityPaused(Activity a) {
        a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) { if (current.get() == a) current.clear(); }
}
