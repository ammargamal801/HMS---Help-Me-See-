package org.hms.prototype;

import android.view.View;
import android.widget.Button;

import androidx.camera.core.CameraControl;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.TorchState;
import androidx.camera.view.LifecycleCameraController;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;

final class CameraButtons {
    private CameraButtons() {}

    static void showFlash(Button button, boolean available, boolean on) {
        button.setText(on ? "Flash off" : "Flash on");
        button.setVisibility(available ? View.VISIBLE : View.GONE);
        VoiceControl.commandsChanged();
    }

    static void connect(LifecycleOwner owner, PreviewView preview, LifecycleCameraController camera,
                        Button flash, Button switchLens, BooleanSupplier canSwitch) {
        if (flash != null) {
            preview.getPreviewStreamState().observe(owner, stream -> {
                CameraInfo info = camera.getCameraInfo();
                boolean available = stream == PreviewView.StreamState.STREAMING
                        && info != null && info.hasFlashUnit();
                showFlash(flash, available, isTorchOn(camera));
            });
            camera.getTorchState().observe(owner, state -> {
                flash.setText(state != null && state == TorchState.ON ? "Flash off" : "Flash on");
                VoiceControl.commandsChanged();
            });
            flash.setOnClickListener(view -> {
                CameraControl control = camera.getCameraControl();
                if (control == null) {
                    Speaker.say("Camera is not ready");
                    return;
                }
                boolean enable = !isTorchOn(camera);
                flash.setEnabled(false);
                ListenableFuture<Void> change = control.enableTorch(enable);
                change.addListener(() -> {
                    flash.setEnabled(true);
                    VoiceControl.commandsChanged();
                    if (!flash.isShown() || camera.getCameraControl() != control) return;
                    try {
                        change.get();
                        Speaker.say(enable ? "Flash on" : "Flash off");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        Speaker.say("Could not change the flash");
                    } catch (ExecutionException | java.util.concurrent.CancellationException error) {
                        Speaker.say("Could not change the flash");
                    }
                }, ContextCompat.getMainExecutor(flash.getContext()));
            });
        }
        if (switchLens != null) {
            preview.getPreviewStreamState().observe(owner, stream -> {
                if (stream != PreviewView.StreamState.STREAMING) return;
                boolean bothCameras = camera.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                        && camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA);
                switchLens.setVisibility(bothCameras ? View.VISIBLE : View.GONE);
                VoiceControl.commandsChanged();
            });
            switchLens.setOnClickListener(view -> {
                if (!canSwitch.getAsBoolean()) {
                    Speaker.say("Finish or cancel capture before switching cameras");
                    return;
                }
                boolean front = !CameraSelector.DEFAULT_FRONT_CAMERA.equals(camera.getCameraSelector());
                try {
                    camera.setCameraSelector(front ? CameraSelector.DEFAULT_FRONT_CAMERA
                            : CameraSelector.DEFAULT_BACK_CAMERA);
                    Speaker.say(front ? "Front camera" : "Back camera");
                } catch (IllegalStateException | IllegalArgumentException error) {
                    Speaker.say("Could not switch cameras");
                }
            });
        }
    }

    private static boolean isTorchOn(LifecycleCameraController camera) {
        Integer state = camera.getTorchState().getValue();
        return state != null && state == TorchState.ON;
    }
}
