package org.hms.prototype;

import android.app.Activity;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LocaleSpan;
import android.util.TypedValue;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfff6f7f2;
    private static final int INK = 0xff122044;
    private static final int BLUE = 0xff2045d4;
    private static final int PANEL = 0xffe9eefb;
    private static final int MUTED = 0xff334463;
    private static final Locale ENGLISH = Locale.US;

    private TextView status;
    private TextView heading;
    private TextView instruction;
    private TextView lastLabel;
    private Button toggle;
    private Button replay;
    private Preview preview;
    private FrameLayout cameraFrame;
    private SurfaceView livePreview;
    private Size previewSize;
    private int previewRotation;
    private boolean previewAttached;
    private Typeface font;
    private MediaPlayer player;
    private Runnable pendingSpeech;
    private boolean describing;
    private CameraFeed.Listener listener;
    private static final int CAMERA_PERMISSION = 71;
    private CameraFeed cameraFeed;
    private final ExecutorService modelWorker = Executors.newSingleThreadExecutor();
    private Future<YoloDetector> model;
    private List<String> categories;
    private int lastResult = -1;
    private int candidate = -1;
    private int consecutive;
    private int emptyFrames;
    private boolean repeatAfterAbsence;
    private long nextAutomaticSpeech;
    private String cameraMessage;


    @Override
    public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        categories = loadCategories();
        model = modelWorker.submit(() -> new YoloDetector(getApplicationContext().getAssets()));
        font = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL);
        buildLayout();
        renderState();
    }

    private void buildLayout() {
        LinearLayout root = column();
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setBackgroundColor(PAPER);
        setContentView(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout body = column();
        body.setPadding(dp(20), 0, dp(20), dp(16));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(62));
        TextView mark = label("", 17, 700, Color.WHITE);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(shape(BLUE, 10, 3, 0));
        mark.setForeground(new Glyph("brand", Color.WHITE, dp(21)));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView brand = label("Help Me See", 18, 700, INK);
        LinearLayout.LayoutParams brandSpace = new LinearLayout.LayoutParams(-1, -2);
        brandSpace.setMarginStart(dp(10));
        header.addView(brand, brandSpace);
        body.addView(header);
        View divider = new View(this);
        divider.setBackgroundColor(0xffd1d8e5);
        body.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        status = label("", 13, 650, INK);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setMinHeight(dp(36));
        status.setPaddingRelative(dp(10), dp(4), dp(12), dp(4));
        status.setCompoundDrawablePadding(dp(8));
        add(body, status, -2, 16);

        lastLabel = label("Last result", 14, 650, 0xff31477a);
        lastLabel.setCompoundDrawablePadding(dp(8));
        addIcon(lastLabel, "sound", 0xff31477a, 18);
        add(body, lastLabel, -2, 16);

        heading = label("", 36, 780, INK);
        heading.setAccessibilityHeading(true);
        add(body, heading, -1, 10);

        instruction = label("Aim the camera at an object to hear what it is.", 16, 450, MUTED);
        instruction.setLineSpacing(dp(3), 1.1f);
        add(body, instruction, -1, 4);

        cameraFrame = new FrameLayout(this);
        cameraFrame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        livePreview = new SurfaceView(this);
        livePreview.setVisibility(View.INVISIBLE);
        livePreview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                attachPreviewWhenReady();
            }

            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                attachPreviewWhenReady();
            }

            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                if (describing && previewAttached) stopDescription();
            }
        });
        cameraFrame.addView(livePreview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        cameraFrame.addOnLayoutChangeListener((view, left, top, right, bottom,
                                             oldLeft, oldTop, oldRight, oldBottom) -> fitPreview());
        preview = new Preview();
        cameraFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams previewSpace = new LinearLayout.LayoutParams(-1, dp(244));
        previewSpace.topMargin = dp(16);
        body.addView(cameraFrame, previewSpace);

        View dockRule = new View(this);
        dockRule.setBackgroundColor(0xffc0cbe2);
        root.addView(dockRule, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout dock = column();
        dock.setPadding(dp(20), dp(19), dp(20), dp(18));
        dock.setBackgroundColor(PANEL);
        root.addView(dock, new LinearLayout.LayoutParams(-1, -2));

        toggle = control(true);
        toggle.setId(R.id.description_toggle);
        toggle.setOnClickListener(view -> toggleDescription());
        add(dock, toggle, -1, 0);

        replay = control(false);
        replay.setId(R.id.repeat_result);
        replay.setText(english("Repeat result"));
        addIcon(replay, "replay", INK, 24);
        replay.setAccessibilityTraversalAfter(R.id.description_toggle);
        replay.setOnClickListener(view -> speakResult(150));
        add(dock, replay, -1, 10);
    }

    private void toggleDescription() {
        if (describing) {
            stopDescription();
            scheduleSpeech(R.raw.stopped, 350);
        } else if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        } else {
            startDescription();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != CAMERA_PERMISSION) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (!isFinishing() && !isDestroyed()) startDescription();
        } else {
            cameraMessage = "Allow camera access to start describing.";
            renderState();
            scheduleSpeech(R.raw.camera_permission, 350);
        }
    }

    private void startDescription() {
        if (describing) return;
        describing = true;
        cameraMessage = null;
        lastResult = -1;
        candidate = -1;
        consecutive = 0;
        emptyFrames = 0;
        repeatAfterAbsence = false;
        nextAutomaticSpeech = 0;
        renderState();
        // Play searching only if a result has not arrived promptly.
        scheduleSpeech(R.raw.searching, 900);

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
            public void onDetection(YoloDetector.Detection detection) {
                runOnUiThread(() -> {
                    if (listener == this) updateDetection(detection);
                });
            }

            @Override
            public void onError() {
                runOnUiThread(() -> {
                    if (listener != this) return;
                    cameraMessage = "The camera or object detection is unavailable.";
                    stopDescription();
                    scheduleSpeech(R.raw.camera_error, 350);
                });
            }
        };
        listener = callbacks;
        cameraFeed = new CameraFeed(this, degrees, model, callbacks);
        cameraFeed.start();
    }

    private void attachPreviewWhenReady() {
        if (!describing || cameraFeed == null || previewSize == null || previewAttached) return;
        SurfaceHolder holder = livePreview.getHolder();
        Rect buffer = holder.getSurfaceFrame();
        if (!holder.getSurface().isValid() || buffer.width() != previewSize.getWidth()
                || buffer.height() != previewSize.getHeight()) return;

        previewAttached = true;
        cameraFeed.attachPreview(holder.getSurface());
    }

    private void fitPreview() {
        if (previewSize == null || cameraFrame.getWidth() == 0 || cameraFrame.getHeight() == 0) return;
        boolean swap = previewRotation == 90 || previewRotation == 270;
        int width = swap ? previewSize.getHeight() : previewSize.getWidth();
        int height = swap ? previewSize.getWidth() : previewSize.getHeight();
        float ratio = Math.min((float) cameraFrame.getWidth() / width,
                (float) cameraFrame.getHeight() / height);
        int fittedWidth = Math.max(1, Math.round(width * ratio));
        int fittedHeight = Math.max(1, Math.round(height * ratio));

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) livePreview.getLayoutParams();
        if (params.width != fittedWidth || params.height != fittedHeight) {
            params.width = fittedWidth;
            params.height = fittedHeight;
            livePreview.setLayoutParams(params);
        }
    }

    private void stopDescription() {
        describing = false;
        listener = null;
        if (cameraFeed != null) {
            cameraFeed.close();
            cameraFeed = null;
        }
        cancelSpeech();
        previewSize = null;
        previewAttached = false;
        renderState();
    }

    private void updateDetection(YoloDetector.Detection detection) {
        int category = detection.category;

        if (category < 0) {
            candidate = -1;
            consecutive = 0;
            if (++emptyFrames >= 5) repeatAfterAbsence = true;
            return;
        }
        emptyFrames = 0;
        if (category == candidate) {
            consecutive++;
        } else {
            candidate = category;
            consecutive = 1;
        }

        boolean quickFirstResult = lastResult < 0 && detection.confidence >= 0.72f;
        if ((!quickFirstResult && consecutive < 2) || (category == lastResult && !repeatAfterAbsence)
                || SystemClock.elapsedRealtime() < nextAutomaticSpeech) return;
        lastResult = category;
        repeatAfterAbsence = false;
        renderResult();
        speakResult(0);
    }

    private void renderState() {
        status.setText(english(describing ? "Description on" : "Description off"));
        status.setBackground(shape(describing ? 0xffe0e9ff : 0xffedf0f7,
                8, 8, describing ? 0xffabbffa : 0xffb7c5dd));
        addIcon(status, describing ? "wave" : "stop", INK, 18);

        // The active label changes on the same native Button, never on a replacement view.
        toggle.setText(english(describing ? "Stop describing" : "Start describing"));
        addIcon(toggle, describing ? "stop" : "camera", Color.WHITE, 24);
        renderResult();
        cameraFrame.setBackgroundColor(describing ? INK : PAPER);
        livePreview.setVisibility(describing ? View.VISIBLE : View.INVISIBLE);
        preview.invalidate();
    }

    private void renderResult() {
        boolean hasResult = describing && lastResult >= 0;
        lastLabel.setVisibility(hasResult ? View.VISIBLE : View.GONE);
        heading.setText(english(hasResult ? categories.get(lastResult) + " ahead" : "What's ahead?"));
        instruction.setText(english(describing ? "Looking for objects…"
                : cameraMessage != null ? cameraMessage : "Aim the camera at an object to hear what it is."));
        instruction.setVisibility(hasResult ? View.GONE : View.VISIBLE);
        // Invisible keeps the dock height and toggle position unchanged.
        replay.setVisibility(hasResult ? View.VISIBLE : View.INVISIBLE);
    }

    private List<String> loadCategories() {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                getAssets().open("coco-en.txt"), StandardCharsets.UTF_8))) {
            List<String> labels = new ArrayList<>(80);
            String label;
            while ((label = input.readLine()) != null) labels.add(label);
            if (labels.size() != 80) throw new IOException("Unexpected number of YOLO categories");
            return labels;
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load description labels", error);
        }
    }

    private void speakResult(long delayMs) {
        if (describing && lastResult >= 0) {
            nextAutomaticSpeech = SystemClock.elapsedRealtime() + 2800;
            String clip = String.format(Locale.ROOT, "obj_%02d", lastResult);
            int clipId = getResources().getIdentifier(clip, "raw", getPackageName());
            if (clipId != 0) scheduleSpeech(clipId, delayMs);
        }
    }

    private void scheduleSpeech(int clip, long delayMs) {
        cancelSpeech();
        pendingSpeech = () -> {
            pendingSpeech = null;
            AudioAttributes audio = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            player = MediaPlayer.create(this, clip, audio, 0);
            if (player != null) {
                player.setOnCompletionListener(completed -> {
                    if (player == completed) {
                        player = null;
                        completed.release();
                    }
                });
                player.start();
            }
        };
        toggle.postDelayed(pendingSpeech, delayMs);
    }

    private void cancelSpeech() {
        if (pendingSpeech != null) {
            toggle.removeCallbacks(pendingSpeech);
            pendingSpeech = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
    }

    @Override
    protected void onStop() {
        if (describing) stopDescription();
        cancelSpeech();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        modelWorker.execute(() -> {
            try {
                model.get().close();
            } catch (Exception error) {
                android.util.Log.w("HMS model", "Cannot release model", error);
            }
        });
        modelWorker.shutdown();
        super.onDestroy();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout layout, View child, int width, int marginTop) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        params.topMargin = dp(marginTop);
        params.gravity = Gravity.START;
        layout.addView(child, params);
    }

    private TextView label(String text, int size, int weight, int color) {
        TextView view = new TextView(this);
        configureText(view, size, weight, color);
        view.setText(english(text));
        return view;
    }

    private Button control(boolean primary) {
        Button view = new Button(this);
        configureText(view, 18, 700, primary ? Color.WHITE : INK);
        view.setAllCaps(false);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(64));
        view.setPaddingRelative(dp(18), dp(8), dp(18), dp(8));
        view.setCompoundDrawablePadding(dp(8));
        view.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x33ffffff : 0x22122044),
                shape(primary ? BLUE : PANEL, 13, 4, primary ? 0 : 0xff526487), null));
        return view;
    }

    private void configureText(TextView view, int size, int weight, int color) {
        view.setTypeface(Typeface.create(font, weight, false));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setTextLocale(ENGLISH);
        view.setTextColor(color);
    }

    private CharSequence english(String text) {
        SpannableString result = new SpannableString(text);
        if (!text.isEmpty()) {
            result.setSpan(new LocaleSpan(ENGLISH), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result;
    }

    private GradientDrawable shape(int color, int radius, int bottomLeft, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        float r = dp(radius);
        float b = dp(bottomLeft);
        shape.setCornerRadii(new float[]{r, r, r, r, r, r, b, b});
        shape.setColor(color);
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private void addIcon(TextView label, String name, int color, int size) {
        Glyph icon = new Glyph(name, color, dp(size));
        icon.setBounds(0, 0, dp(size), dp(size));
        label.setCompoundDrawablesRelative(icon, null, null, null);
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private final class Preview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        Preview() {
            super(MainActivity.this);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w == 0 || h == 0) return;
            float r = dp(24);
            float b = dp(6);
            Path outline = new Path();
            outline.addRoundRect(new RectF(0, 0, w, h),
                    new float[]{r, r, r, r, r, r, b, b}, Path.Direction.CW);
            paint.setStyle(Paint.Style.FILL);
            if (describing) {
                // Cover the corners of the independent SurfaceView without copying its pixels.
                Path corners = new Path();
                corners.setFillType(Path.FillType.EVEN_ODD);
                corners.addRect(0, 0, w, h, Path.Direction.CW);
                corners.addPath(outline);
                paint.setColor(PAPER);
                canvas.drawPath(corners, paint);
            }
            canvas.save();
            canvas.clipPath(outline);
            if (!describing) drawRestingFrame(canvas, w, h);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            float x = w * (describing ? .19f : .18f);
            float y = h * (describing ? .10f : .14f);
            float arm = dp(20);
            drawCorners(canvas, paint, x, y, w - x, h - y, arm);
            canvas.restore();
        }

        private void drawRestingFrame(Canvas canvas, float w, float h) {
            canvas.drawColor(0xff173ac6);
            paint.setColor(0x318cacff);
            paint.setStrokeWidth(dp(1));
            for (int x = dp(17); x < w; x += dp(26)) canvas.drawLine(x, 0, x, h, paint);
            for (int y = dp(6); y < h; y += dp(26)) canvas.drawLine(0, y, w, y, paint);

            float middleX = w / 2;
            float middleY = h / 2;
            int[] colors = {0xffafc5ff, 0xff2c56e7, 0xff91adff, 0xffefff92};
            int[] horizontal = {1, -8, -16, -35};
            int[] widths = {78, 64, 49, 55};
            int[] heights = {124, 95, 67, 40};
            for (int i = 0; i < colors.length; i++) {
                paint.setColor(colors[i]);
                paint.setStyle(i == 0 ? Paint.Style.STROKE : Paint.Style.FILL);
                paint.setStrokeWidth(dp(2));
                float x = middleX + dp(horizontal[i]);
                float half = dp(heights[i]) / 2f;
                float radius = dp(Math.min(heights[i] / 2f, widths[i]));
                Path wave = new Path();
                wave.addRoundRect(new RectF(x, middleY - half, x + dp(widths[i]), middleY + half),
                        new float[]{0, 0, radius, radius, radius, radius, 0, 0}, Path.Direction.CW);
                canvas.drawPath(wave, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(dp(24), dp(24), dp(2.5f), paint);
            canvas.drawCircle(w - dp(24), h - dp(24), dp(2.5f), paint);
        }
    }

    private static void drawCorners(Canvas canvas, Paint paint, float left, float top,
                                    float right, float bottom, float arm) {
        Path path = new Path();
        float curve = arm * .40f;
        path.moveTo(left, top + arm);
        path.lineTo(left, top + curve);
        path.quadTo(left, top, left + curve, top);
        path.lineTo(left + arm, top);
        path.moveTo(right - arm, top);
        path.lineTo(right - curve, top);
        path.quadTo(right, top, right, top + curve);
        path.lineTo(right, top + arm);
        path.moveTo(right, bottom - arm);
        path.lineTo(right, bottom - curve);
        path.quadTo(right, bottom, right - curve, bottom);
        path.lineTo(right - arm, bottom);
        path.moveTo(left + arm, bottom);
        path.lineTo(left + curve, bottom);
        path.quadTo(left, bottom, left, bottom - curve);
        path.lineTo(left, bottom - arm);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static final class Glyph extends Drawable {
        private final String name;
        private final int size;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(String name, int color, int size) {
            this.name = name;
            this.size = size;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(1.8f);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect box = getBounds();
            canvas.save();
            canvas.translate(box.exactCenterX() - size / 2f, box.exactCenterY() - size / 2f);
            canvas.scale(size / 24f, size / 24f);
            paint.setStyle(Paint.Style.STROKE);
            switch (name) {
                case "camera":
                    Path camera = new Path();
                    camera.moveTo(3, 7); camera.lineTo(7, 7); camera.lineTo(9, 4);
                    camera.lineTo(15, 4); camera.lineTo(17, 7); camera.lineTo(21, 7);
                    camera.lineTo(21, 20); camera.lineTo(3, 20); camera.close();
                    canvas.drawPath(camera, paint);
                    canvas.drawCircle(12, 13, 3.3f, paint);
                    break;
                case "stop":
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(6, 6, 18, 18, 1.5f, 1.5f, paint);
                    break;
                case "wave":
                case "sound":
                    for (int i = -2; i <= 2; i++) {
                        float half = 8 - Math.abs(i) * 3;
                        canvas.drawLine(12 + 4 * i, 12 - half, 12 + 4 * i, 12 + half, paint);
                    }
                    break;
                case "replay":
                    canvas.drawArc(3, 3, 21, 21, 44, 304, false, paint);
                    canvas.drawLine(21, 5, 21, 10, paint);
                    canvas.drawLine(21, 10, 16, 10, paint);
                    break;
                case "brand":
                    drawCorners(canvas, paint, 3, 3, 21, 21, 6);
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawArc(7, 7, 17, 17, -90, 180, false, paint);
                    break;
                default:
                    throw new IllegalArgumentException(name);
            }
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
