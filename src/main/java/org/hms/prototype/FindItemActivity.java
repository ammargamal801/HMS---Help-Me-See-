package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class FindItemActivity extends Activity {
    private static final int PAPER = 0xfff6f7f2;
    private static final int INK = 0xff122044;
    private static final int BLUE = 0xff2045d4;
    private static final int PANEL = 0xffe9eefb;
    private static final int MUTED = 0xff334463;
    private static final int CAMERA_PERMISSION = 72;

    private static final String[] TARGET_ITEMS = {
            "cup", "bottle", "cell phone", "backpack",
            "handbag", "book", "remote", "laptop", "chair"
    };

    private LinearLayout selectionSection;
    private LinearLayout cameraSection;
    private TextView statusText;
    private TextView resultHeading;
    private TextView timingText;
    private Button repeatButton;
    private Button flashButton;
    private FrameLayout cameraFrame;
    private SurfaceView livePreview;
    private BoxOverlay boxOverlay;

    private Size previewSize;
    private int previewRotation;
    private boolean previewAttached;
    private boolean searching;
    private CameraFeed cameraFeed;
    private CameraFeed.Listener listener;

    private final ExecutorService modelWorker = Executors.newSingleThreadExecutor();
    private Future<YoloDetector> model;
    private List<String> categories;

    private YoloDetector.Detection currentDetection;
    private String selectedItem;
    private int selectedCategoryIndex = -1;
    private String lastSpokenSentence;
    private int consecutiveMatches;
    private int emptyFrames;
    private boolean canAnnounceAgain = true;
    private long nextSpeechTime;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Speaker.init(this);
        categories = loadCategories();
        model = modelWorker.submit(() -> new YoloDetector(getApplicationContext().getAssets()));
        buildLayout();
        Speaker.say("Find my item. Choose an item to look for.");
    }

    private void buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        root.setPadding(dp(20), dp(16), dp(20), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("Find my item");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTextColor(INK);
        title.setAccessibilityHeading(true);
        root.addView(title);

        selectionSection = new LinearLayout(this);
        selectionSection.setOrientation(LinearLayout.VERTICAL);

        TextView prompt = new TextView(this);
        prompt.setText("Choose an item to look for:");
        prompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        prompt.setTextColor(MUTED);
        prompt.setPadding(0, dp(8), 0, dp(12));
        selectionSection.addView(prompt);

        for (String item : TARGET_ITEMS) {
            Button btn = makeButton(capitalize(item), BLUE, Color.WHITE);
            btn.setOnClickListener(v -> onItemChosen(item));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(10);
            selectionSection.addView(btn, params);
        }
        root.addView(selectionSection, new LinearLayout.LayoutParams(-1, -2));

        cameraSection = new LinearLayout(this);
        cameraSection.setOrientation(LinearLayout.VERTICAL);
        cameraSection.setVisibility(View.GONE);

        statusText = new TextView(this);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusText.setTextColor(MUTED);
        statusText.setPadding(0, dp(8), 0, dp(4));
        cameraSection.addView(statusText);

        resultHeading = new TextView(this);
        resultHeading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        resultHeading.setTextColor(INK);
        resultHeading.setAccessibilityHeading(true);
        cameraSection.addView(resultHeading);

        timingText = new TextView(this);
        timingText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        timingText.setTextColor(0xff31477a);
        timingText.setPadding(0, dp(4), 0, dp(12));
        cameraSection.addView(timingText);

        cameraFrame = new FrameLayout(this);
        cameraFrame.setBackgroundColor(INK);
        cameraFrame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        livePreview = new SurfaceView(this);
        livePreview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                attachPreviewWhenReady();
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                attachPreviewWhenReady();
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                if (searching && previewAttached) stopSearch();
            }
        });
        cameraFrame.addView(livePreview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        boxOverlay = new BoxOverlay();
        cameraFrame.addView(boxOverlay, new FrameLayout.LayoutParams(-1, -1));
        cameraFrame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPreview());

        LinearLayout.LayoutParams camParams = new LinearLayout.LayoutParams(-1, dp(208));
        camParams.bottomMargin = dp(14);
        cameraSection.addView(cameraFrame, camParams);

        repeatButton = makeButton("Repeat", PANEL, INK);
        repeatButton.setVisibility(View.GONE);
        repeatButton.setOnClickListener(v -> {
            if (lastSpokenSentence != null) Speaker.say(lastSpokenSentence);
        });
        LinearLayout.LayoutParams repParams = new LinearLayout.LayoutParams(-1, -2);
        repParams.bottomMargin = dp(10);
        cameraSection.addView(repeatButton, repParams);

        Button changeBtn = makeButton("Choose another item", BLUE, Color.WHITE);
        changeBtn.setOnClickListener(v -> returnToList());
        cameraSection.addView(changeBtn, new LinearLayout.LayoutParams(-1, -2));

        flashButton = UiKit.button(this, "Flash on", UiKit.GREY);
        flashButton.setVisibility(View.GONE);
        flashButton.setOnClickListener(view -> {
            UiKit.feedback(view);
            if (cameraFeed != null) cameraFeed.toggleFlash();
        });
        cameraSection.addView(flashButton, UiKit.params(this, 8));

        root.addView(cameraSection, new LinearLayout.LayoutParams(-1, -2));
    }

    private void onItemChosen(String item) {
        selectedItem = item;
        selectedCategoryIndex = findCategoryIndex(item);
        if (selectedCategoryIndex < 0) return;

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Speaker.say("Allow camera access to find the chosen item.");
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        } else {
            startSearch();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == CAMERA_PERMISSION && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED && selectedItem != null) {
            startSearch();
        }
    }

    private void startSearch() {
        if (searching) return;
        searching = true;
        currentDetection = null;
        lastSpokenSentence = null;
        consecutiveMatches = 0;
        emptyFrames = 0;
        canAnnounceAgain = true;
        nextSpeechTime = 0;

        selectionSection.setVisibility(View.GONE);
        cameraSection.setVisibility(View.VISIBLE);
        repeatButton.setVisibility(View.GONE);
        statusText.setText("Searching for " + selectedItem);
        Speaker.say("Searching for " + selectedItem + ". Move the camera slowly.");
        VoiceControl.commandsChanged();
        resultHeading.setText("Looking for " + selectedItem + "...");
        timingText.setText("Frame time: -- ms");
        boxOverlay.invalidate();

        int targetIdx = selectedCategoryIndex;
        modelWorker.execute(() -> {
            try {
                model.get().setTargetCategory(targetIdx);
            } catch (Exception ignored) {
            }
        });

        int display = getWindowManager().getDefaultDisplay().getRotation();
        int degrees = display == Surface.ROTATION_90 ? 90
                : display == Surface.ROTATION_180 ? 180 : display == Surface.ROTATION_270 ? 270 : 0;

        CameraFeed.Listener callbacks = new CameraFeed.Listener() {
            @Override
            public void onPreviewFormat(Size size, int rotation) {
                runOnUiThread(() -> {
                    if (listener != this) return;
                    previewSize = size;
                    previewRotation = rotation;
                    livePreview.getHolder().setFixedSize(size.getWidth(), size.getHeight());
                    fitPreview();
                    attachPreviewWhenReady();
                });
            }

            @Override
            public void onFlashState(boolean available, boolean on, boolean announce) {
                runOnUiThread(() -> {
                    if (listener != this) return;
                    CameraButtons.showFlash(flashButton, available, on);
                    if (announce) Speaker.say(on ? "Flash on" : "Flash off");
                });
            }

            @Override
            public void onFlashError() {
                runOnUiThread(() -> {
                    if (listener == this) Speaker.say("Could not change the flash");
                });
            }

            @Override
            public void onDetection(YoloDetector.Detection detection) {
                runOnUiThread(() -> {
                    if (listener == this) handleTargetDetection(detection);
                });
            }

            @Override
            public void onError() {
                runOnUiThread(() -> {
                    if (listener != this) return;
                    statusText.setText("Camera unavailable.");
                    Speaker.say("Camera unavailable. Choose another item or go back.");
                    stopSearch();
                });
            }
        };
        listener = callbacks;
        cameraFeed = new CameraFeed(this, degrees, model, callbacks);
        cameraFeed.start();
    }

    private void handleTargetDetection(YoloDetector.Detection detection) {
        timingText.setText("Frame time: " + detection.inferenceMs + " ms");

        if (detection.category != selectedCategoryIndex) {
            consecutiveMatches = 0;
            emptyFrames++;
            if (emptyFrames >= 2) {
                currentDetection = null;
                boxOverlay.invalidate();
            }
            if (emptyFrames >= 5) canAnnounceAgain = true;
            return;
        }

        emptyFrames = 0;
        consecutiveMatches++;
        currentDetection = detection;
        boxOverlay.invalidate();

        boolean confidentFirst = canAnnounceAgain && detection.confidence >= 0.65f;
        if (!confidentFirst && consecutiveMatches < 2) return;
        if (!canAnnounceAgain && SystemClock.elapsedRealtime() < nextSpeechTime) return;

        String sentence = capitalize(selectedItem) + " found, " + detection.position();
        lastSpokenSentence = sentence;
        canAnnounceAgain = false;
        nextSpeechTime = SystemClock.elapsedRealtime() + 3200;

        statusText.setText("Found!");
        resultHeading.setText(sentence);
        repeatButton.setVisibility(View.VISIBLE);
        UiKit.feedback(resultHeading);
        VoiceControl.commandsChanged();
        Speaker.say(sentence);
    }

    private void returnToList() {
        stopSearch();
        Speaker.stop();
        cameraSection.setVisibility(View.GONE);
        selectionSection.setVisibility(View.VISIBLE);
    }

    private void stopSearch() {
        CameraButtons.showFlash(flashButton, false, false);
        searching = false;
        listener = null;
        currentDetection = null;
        if (cameraFeed != null) {
            cameraFeed.close();
            cameraFeed = null;
        }
        previewSize = null;
        previewAttached = false;
        if (boxOverlay != null) boxOverlay.invalidate();
    }

    private void attachPreviewWhenReady() {
        if (!searching) return;
        if (cameraFeed == null) return;
        if (previewSize == null) return;
        if (previewAttached) return;
        SurfaceHolder holder = livePreview.getHolder();
        Rect buffer = holder.getSurfaceFrame();
        if (!holder.getSurface().isValid()) return;
        if (buffer.width() != previewSize.getWidth()) return;
        if (buffer.height() != previewSize.getHeight()) return;
        previewAttached = true;
        cameraFeed.attachPreview(holder.getSurface());
    }

    private void fitPreview() {
        if (previewSize == null) return;
        if (cameraFrame.getWidth() == 0) return;
        if (cameraFrame.getHeight() == 0) return;
        boolean swap = (previewRotation == 90) || (previewRotation == 270);
        int w = swap ? previewSize.getHeight() : previewSize.getWidth();
        int h = swap ? previewSize.getWidth() : previewSize.getHeight();
        float ratio = Math.min((float) cameraFrame.getWidth() / w, (float) cameraFrame.getHeight() / h);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) livePreview.getLayoutParams();
        params.width = Math.max(1, Math.round(w * ratio));
        params.height = Math.max(1, Math.round(h * ratio));
        livePreview.setLayoutParams(params);
    }

    private int findCategoryIndex(String name) {
        for (int i = 0; i < categories.size(); i++) {
            if (categories.get(i).trim().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private List<String> loadCategories() {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                getAssets().open("coco-en.txt"), StandardCharsets.UTF_8))) {
            List<String> labels = new ArrayList<>(80);
            String line;
            while ((line = input.readLine()) != null) labels.add(line);
            return labels;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load categories", e);
        }
    }

    private static String capitalize(String text) {
        if (text == null) return "";
        if (text.isEmpty()) return "";
        return text.substring(0, 1).toUpperCase(Locale.US) + text.substring(1);
    }

    private Button makeButton(String text, int bgColor, int textColor) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        button.setTextColor(textColor);
        button.setMinHeight(dp(72));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bgColor);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        return button;
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onStop() {
        if (searching) stopSearch();
        Speaker.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        modelWorker.execute(() -> {
            try {
                model.get().close();
            } catch (Exception ignored) {
            }
        });
        modelWorker.shutdown();
        super.onDestroy();
    }

    private final class BoxOverlay extends View {
        private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tagBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tagTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BoxOverlay() {
            super(FindItemActivity.this);
            boxPaint.setStyle(Paint.Style.STROKE);
            boxPaint.setColor(0xff00e676);
            boxPaint.setStrokeWidth(dp(3));

            tagBgPaint.setStyle(Paint.Style.FILL);
            tagBgPaint.setColor(0xcc122044);

            tagTextPaint.setColor(Color.WHITE);
            tagTextPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                    13, getResources().getDisplayMetrics()));
            tagTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            YoloDetector.Detection det = currentDetection;
            if (!searching) return;
            if (det == null) return;
            if (det.category < 0) return;

            float previewLeft = livePreview.getLeft();
            float previewTop = livePreview.getTop();
            float previewW = livePreview.getWidth();
            float previewH = livePreview.getHeight();
            if (previewW <= 0) return;
            if (previewH <= 0) return;

            float left = previewLeft + det.normLeft * previewW;
            float top = previewTop + det.normTop * previewH;
            float right = previewLeft + det.normRight * previewW;
            float bottom = previewTop + det.normBottom * previewH;

            RectF rect = new RectF(left, top, right, bottom);
            canvas.drawRoundRect(rect, dp(8), dp(8), boxPaint);

            String tag = capitalize(selectedItem) + " found - " + det.position();
            float textWidth = tagTextPaint.measureText(tag);
            float padX = dp(8);
            float tagW = textWidth + padX * 2;
            float tagHeight = tagTextPaint.getFontSpacing() + dp(8);
            float tagLeft = Math.min(left, Math.max(dp(4), getWidth() - tagW - dp(4)));
            float tagTop = Math.max(dp(4), top - tagHeight - dp(4));
            RectF tagRect = new RectF(tagLeft, tagTop, tagLeft + tagW, tagTop + tagHeight);
            canvas.drawRoundRect(tagRect, dp(6), dp(6), tagBgPaint);
            canvas.drawText(tag, tagLeft + padX, tagTop + dp(4) - tagTextPaint.ascent(), tagTextPaint);
        }
    }
}
