package org.hms.prototype;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.Future;

final class CameraFeed {
    interface Listener {
        void onPreviewFormat(Size size, int rotation);
        void onFlashState(boolean available, boolean on, boolean announce);
        void onFlashError();
        void onDetection(YoloDetector.Detection detection);
        void onError();
    }

    private final Context context;
    private final Listener listener;
    private final int displayRotation;
    private final HandlerThread thread = new HandlerThread("HMS camera");
    private final HandlerThread analysisThread = new HandlerThread("HMS YOLO");
    private final Handler worker;
    private final Handler analysis;

    private volatile boolean closed;
    private volatile boolean analysisBusy;
    private String cameraId;
    private Surface previewSurface;
    private boolean opening;
    private boolean failed;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private CaptureRequest.Builder previewRequest;
    private boolean hasFlash;
    private boolean torchOn;
    private ImageReader reader;
    private final Future<YoloDetector> detector;
    private int rotation;
    private long nextFrame;
    private int[] pixels;

    CameraFeed(Context context, int displayRotation, Future<YoloDetector> detector, Listener listener) {
        this.context = context.getApplicationContext();
        this.displayRotation = displayRotation;
        this.listener = listener;
        this.detector = detector;
        thread.start();
        worker = new Handler(thread.getLooper());
        analysisThread.start();
        analysis = new Handler(analysisThread.getLooper());
    }

    void start() {
        worker.post(this::prepare);
    }

    void attachPreview(Surface surface) {
        worker.post(() -> open(surface));
    }

    void close() {
        closed = true;
        worker.post(this::release);
    }

    void toggleFlash() {
        worker.post(() -> {
            if (closed || failed || !hasFlash || session == null || previewRequest == null) return;
            boolean enable = !torchOn;
            previewRequest.set(CaptureRequest.FLASH_MODE,
                    enable ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            try {
                session.setRepeatingRequest(previewRequest.build(), null, worker);
                torchOn = enable;
                listener.onFlashState(true, torchOn, true);
            } catch (CameraAccessException | IllegalArgumentException | IllegalStateException error) {
                previewRequest.set(CaptureRequest.FLASH_MODE,
                        torchOn ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
                listener.onFlashError();
            }
        });
    }

    private void prepare() {
        if (closed) return;
        try {
            CameraManager manager = context.getSystemService(CameraManager.class);
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                if (!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                        .equals(info.get(CameraCharacteristics.LENS_FACING))) continue;
                StreamConfigurationMap config = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (config == null) continue;
                Size displaySize = previewSize(config.getOutputSizes(SurfaceHolder.class));
                Size analysisSize = previewSize(config.getOutputSizes(ImageFormat.YUV_420_888));
                if (displaySize == null || analysisSize == null) continue;
                Integer sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                rotation = ((sensor == null ? 0 : sensor) - displayRotation + 360) % 360;
                cameraId = id;
                hasFlash = Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
                reader = ImageReader.newInstance(analysisSize.getWidth(), analysisSize.getHeight(),
                        ImageFormat.YUV_420_888, 4);
                reader.setOnImageAvailableListener(this::handleFrame, worker);
                listener.onPreviewFormat(displaySize, rotation);
                return;
            }
            fail(new IllegalStateException("No compatible rear camera"));
        } catch (Exception | LinkageError error) {
            fail(error);
        }
    }

    @SuppressLint("MissingPermission") // MainActivity requests permission before starting this feed.
    private void open(Surface surface) {
        if (closed || failed || opening || camera != null) return;
        if (cameraId == null || !surface.isValid()) {
            fail(new IllegalStateException("Camera preview surface unavailable"));
            return;
        }
        try {
            previewSurface = surface;
            opening = true;
            context.getSystemService(CameraManager.class).openCamera(cameraId, cameraEvents, worker);
        } catch (Exception | LinkageError error) {
            opening = false;
            fail(error);
        }
    }

    private final CameraDevice.StateCallback cameraEvents = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice device) {
            opening = false;
            if (closed || failed) {
                device.close();
                release();
                return;
            }
            camera = device;
            configure();
        }

        @Override
        public void onDisconnected(CameraDevice device) {
            opening = false;
            device.close();
            fail(new IllegalStateException("Camera disconnected"));
        }

        @Override
        public void onError(CameraDevice device, int error) {
            opening = false;
            device.close();
            fail(new IllegalStateException("Camera error " + error));
        }
    };

    private void configure() {
        try {
            camera.createCaptureSession(Arrays.asList(previewSurface, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession next) {
                            if (closed || failed) {
                                next.close();
                                return;
                            }
                            session = next;
                            try {
                                CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                request.addTarget(previewSurface);
                                request.addTarget(reader.getSurface());
                                session.setRepeatingRequest(request.build(), null, worker);
                                previewRequest = request;
                                listener.onFlashState(hasFlash, false, false);
                            } catch (CameraAccessException | IllegalStateException error) {
                                fail(error);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession next) {
                            next.close();
                            fail(new IllegalStateException("Camera preview unavailable"));
                        }
                    }, worker);
        } catch (CameraAccessException | IllegalStateException error) {
            fail(error);
        }
    }

    private void handleFrame(ImageReader source) {
        Image image = null;
        try {
            image = source.acquireLatestImage();
            if (image == null || closed || failed || analysisBusy) return;
            long now = SystemClock.elapsedRealtime();
            if (now < nextFrame) return;
            nextFrame = now + 280;
            analysisBusy = true;
            Image next = image;
            if (analysis.post(() -> analyze(next))) {
                image = null;
            } else {
                analysisBusy = false;
            }
        } catch (RuntimeException error) {
            fail(error);
        } finally {
            if (image != null) image.close();
        }
    }

    private void analyze(Image image) {
        Bitmap frame = null;
        try {
            // Release the camera buffer before running YOLO. The camera thread keeps draining frames.
            try (Image captured = image) {
                if (closed) return;
                frame = toBitmap(captured);
            }
            if (!closed) {
                YoloDetector model = detector.get();
                if (closed) return;
                YoloDetector.Detection detection = model.detect(frame);
                if (!closed) listener.onDetection(detection);
            }
        } catch (Exception | LinkageError error) {
            if (!closed) worker.post(() -> fail(error));
        } finally {
            if (frame != null) frame.recycle();
            analysisBusy = false;
        }
    }

    private Bitmap toBitmap(Image image) {
        Rect crop = image.getCropRect();
        Image.Plane[] planes = image.getPlanes();
        int width = crop.width();
        int height = crop.height();
        if (pixels == null || pixels.length != width * height) pixels = new int[width * height];
        ByteBuffer yChannel = planes[0].getBuffer();
        ByteBuffer uChannel = planes[1].getBuffer();
        ByteBuffer vChannel = planes[2].getBuffer();
        int yStride = planes[0].getRowStride();
        int uStride = planes[1].getRowStride();
        int vStride = planes[2].getRowStride();
        int yPixel = planes[0].getPixelStride();
        int uPixel = planes[1].getPixelStride();
        int vPixel = planes[2].getPixelStride();
        for (int y = 0; y < height; y++) {
            int row = crop.top + y;
            int yRow = yChannel.position() + row * yStride;
            int uRow = uChannel.position() + (row / 2) * uStride;
            int vRow = vChannel.position() + (row / 2) * vStride;
            for (int x = 0; x < width; x++) {
                int col = crop.left + x;
                int yy = Math.max(0, (yChannel.get(yRow + col * yPixel) & 255) - 16);
                int uu = (uChannel.get(uRow + (col / 2) * uPixel) & 255) - 128;
                int vv = (vChannel.get(vRow + (col / 2) * vPixel) & 255) - 128;
                int red = clamp((298 * yy + 409 * vv + 128) >> 8);
                int green = clamp((298 * yy - 100 * uu - 208 * vv + 128) >> 8);
                int blue = clamp((298 * yy + 516 * uu + 128) >> 8);
                pixels[y * width + x] = 0xff000000 | red << 16 | green << 8 | blue;
            }
        }
        Bitmap bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        if (rotation == 0) return bitmap;
        Matrix transform = new Matrix();
        transform.postRotate(rotation);
        Bitmap upright = Bitmap.createBitmap(bitmap, 0, 0, width, height, transform, true);
        bitmap.recycle();
        return upright;
    }

    private static int clamp(int value) {
        return Math.min(255, Math.max(0, value));
    }

    private static Size previewSize(Size[] sizes) {
        if (sizes == null) return null;
        Size best = null;
        int difference = Integer.MAX_VALUE;
        for (Size size : sizes) {
            int distance = Math.abs(size.getWidth() - 640) + Math.abs(size.getHeight() - 480);
            if (distance < difference) {
                best = size;
                difference = distance;
            }
        }
        return best;
    }

    private void fail(Throwable error) {
        if (!closed && !failed) {
            Log.w("HMS camera", "Live description stopped", error);
            failed = true;
            listener.onError();
        }
        release();
    }

    private void release() {
        if (session != null) {
            session.close();
            session = null;
        }
        if (camera != null) {
            camera.close();
            camera = null;
        }
        if (reader != null) {
            ImageReader closing = reader;
            reader = null;
            closing.setOnImageAvailableListener(null, null);
            // Close only after the analysis worker releases its last image.
            analysis.post(closing::close);
        }
        analysisThread.quitSafely();
        // Let an in-flight camera open callback close its device before stopping the handler.
        if (!opening) thread.quitSafely();
    }
}
