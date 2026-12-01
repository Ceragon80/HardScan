package io.hardscan.mobile;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Size;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraState;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import zxingcpp.BarcodeReader;

@OptIn(markerClass = ExperimentalCamera2Interop.class)
public final class ScanActivity extends ComponentActivity {
    static final String CODE = "barcode";
    static final String FORMAT = "format";
    static final String PHOTO_ONLY = "photoOnly";

    private final ExecutorService analyzer = Executors.newSingleThreadExecutor();

    private record Code(String value, String format) {}

    private final Set<Code> found = new LinkedHashSet<>();
    private volatile int cameraGeneration;
    private volatile boolean choosing;
    private volatile boolean photoBusy;
    private final BarcodeDecoder decoder = new BarcodeDecoder();
    private PreviewView viewfinder;
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;
    private Camera camera;
    private Button lensButton;
    private Button torchButton;
    private Button closeUpButton;
    private Button resultsButton;
    private TextView status;
    private List<ScanLens> lenses = new ArrayList<>();
    private ScanLens lens;
    private SeekBar focusDistance;
    private TextView focusLabel;
    private Button photoButton;
    private Button captureButton;
    private String captureName;
    private Uri pendingPhoto;
    private boolean photoOnly;
    private boolean focusOnPreview;
    private int focusRequest;
    private int manualDistance;
    private final ActivityResultLauncher<String> photoPicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::photoSelected);
    private final ActivityResultLauncher<Uri> systemCamera =
            registerForActivityResult(new ActivityResultContracts.TakePicture(), this::captureFinished);
    private final ActivityResultLauncher<String> capturePermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), allowed -> {
                if (allowed) launchSystemCamera();
                else status.setText("Разрешите доступ к камере для съёмки бирки");
            });
    private String restoredLens;
    private boolean closeUp;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        if (state != null) restore(state);
        photoOnly = getIntent().getBooleanExtra(PHOTO_ONLY, false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        viewfinder = new PreviewView(this);
        viewfinder.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        viewfinder.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        viewfinder.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                view.performClick();
                focusAt(event.getX(), event.getY());
            }
            return true;
        });
        root.addView(viewfinder, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(16), dp(12), dp(16), dp(8));
        controls.setBackgroundColor(0xe60e141b);
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        Ui.insets(controls, photoOnly);

        status = new TextView(this);
        status.setTextSize(16);
        status.setText(R.string.scan_aim_camera);
        controls.addView(status);

        LinearLayout buttons = new LinearLayout(this);
        controls.addView(buttons);
        addButton(buttons, "Назад", this::finish);
        lensButton = addButton(buttons, "Камера", this::chooseLens);
        closeUpButton = addButton(buttons, "Макро", this::toggleCloseUp);
        torchButton = addButton(buttons, "Фонарь", () -> {
            if (camera != null) {
                Integer current = camera.getCameraInfo().getTorchState().getValue();
                camera.getCameraControl().enableTorch(current == null || current == 0);
            }
        });
        focusLabel = new TextView(this);
        focusLabel.setText("Ручной фокус · вправо для более близкой бирки");
        focusLabel.setVisibility(View.GONE);
        controls.addView(focusLabel);
        focusDistance = new SeekBar(this);
        focusDistance.setContentDescription("Фокус: от автофокуса до минимальной дистанции");
        focusDistance.setMax(100);
        focusDistance.setVisibility(View.GONE);
        focusDistance.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) setMacroDistance(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        controls.addView(focusDistance);

        LinearLayout selection = new LinearLayout(this);
        controls.addView(selection);
        photoButton = addButton(selection, "Из галереи", this::openPhotoPicker);
        resultsButton = addButton(selection, "", this::chooseCode);
        LinearLayout capture = new LinearLayout(this);
        controls.addView(capture);
        captureButton = addButton(capture, "Снять штатной камерой", this::requestSystemCamera);
        updateResults();
        lensButton.setEnabled(false);
        closeUpButton.setEnabled(false);
        torchButton.setEnabled(false);
        setContentView(root);
        viewfinder.getPreviewStreamState().observe(this, stream -> {
            if (stream == PreviewView.StreamState.STREAMING) focusWhenReady();
        });
        if (photoOnly) {
            viewfinder.setVisibility(View.GONE);
            lensButton.setVisibility(View.GONE);
            closeUpButton.setVisibility(View.GONE);
            torchButton.setVisibility(View.GONE);
            status.setText("Снимите этикетку или выберите готовый снимок");
            if (state == null) {
                Uri attachedPhoto = getIntent().getData();
                if (attachedPhoto != null) photoSelected(attachedPhoto);
            }
        }
        if (state != null && pendingPhoto != null) photoSelected(pendingPhoto);
        if (photoOnly) return;

        var permission = registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                allowed -> {
                    if (allowed) startCamera();
                    else status.setText(R.string.scan_permission_denied);
                });
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) startCamera();
        else permission.launch(Manifest.permission.CAMERA);
    }

    private Button addButton(LinearLayout row, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private void startCamera() {
        var request = ProcessCameraProvider.getInstance(this);
        request.addListener(() -> {
            if (isFinishing() || isDestroyed()) return;
            try {
                provider = request.get();
                lenses = ScanLens.available(getSystemService(CameraManager.class), provider.getAvailableCameraInfos());
                if (lenses.isEmpty()) throw new IllegalStateException("Нет камеры");
                lens = lensByKey(restoredLens);
                if (lens == null) {
                    lens = lenses.get(0);
                    for (ScanLens option : lenses) {
                        if (option.rear() && option.physicalId() == null) {
                            lens = option;
                            break;
                        }
                    }
                }
                lensButton.setEnabled(lenses.size() > 1);
                closeUpButton.setEnabled(true);
                if (captureName == null) bindCamera();
            } catch (Exception e) {
                status.setText(R.string.scan_camera_unavailable);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void chooseLens() {
        String[] labels = new String[lenses.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = lenses.get(i).label();
        new AlertDialog.Builder(this).setTitle("Модуль камеры")
                .setSingleChoiceItems(labels, lenses.indexOf(lens), (dialog, index) -> {
                    dialog.dismiss();
                    ScanLens selected = lenses.get(index);
                    if (!selected.equals(lens)) {
                        lens = selected;
                        manualDistance = 0;
                        bindCamera();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private ScanLens lensByKey(String key) {
        for (ScanLens option : lenses) {
            if (option.key().equals(key)) return option;
        }
        return null;
    }

    private void toggleCloseUp() {
        if (camera == null) return;
        closeUp = !closeUp;
        if (closeUp) {
            updateMacroControls();
            focusOnPreview = true;
            focusWhenReady();
        } else {
            focusOnPreview = false;
            clearManualFocus();
            camera.getCameraControl().cancelFocusAndMetering();
            updateMacroControls();
            status.setText(R.string.scan_aim_camera);
        }
    }

    private boolean supportsManualFocus() {
        ScanLens parent = lens == null ? null : lensByKey(lens.cameraId());
        return lens != null && lens.manualFocus() && parent != null && parent.manualFocus();
    }

    private void updateMacroControls() {
        closeUpButton.setText(closeUp ? "Макро ✓" : "Макро");
        int visibility = closeUp && supportsManualFocus() ? View.VISIBLE : View.GONE;
        focusLabel.setVisibility(visibility);
        focusDistance.setVisibility(visibility);
        focusDistance.setProgress(manualDistance);
    }

    private void focusWhenReady() {
        if (focusOnPreview && viewfinder.getPreviewStreamState().getValue() == PreviewView.StreamState.STREAMING
                && viewfinder.getWidth() > 0 && viewfinder.getHeight() > 0) {
            focusOnPreview = false;
            if (manualDistance > 0 && supportsManualFocus()) setMacroDistance(manualDistance);
            else focusAt(viewfinder.getWidth() / 2f, viewfinder.getHeight() / 2f);
        }
    }

    private void setMacroDistance(int progress) {
        if (camera == null || !closeUp || !supportsManualFocus()) return;
        if (progress == 0) {
            focusAt(viewfinder.getWidth() / 2f, viewfinder.getHeight() / 2f);
            return;
        }
        manualDistance = progress;
        var active = camera;
        int request = ++focusRequest;
        float diopters = lens.nearFocus() * progress / 100f;
        var options = new CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
                .build();
        var result = Camera2CameraControl.from(active.getCameraControl()).setCaptureRequestOptions(options);
        result.addListener(() -> {
            if (active != camera || request != focusRequest || photoBusy || isDestroyed()) return;
            try {
                result.get();
                status.setText("Ручной фокус. Двигайте ползунок до резкой бирки");
            } catch (Exception e) {
                clearManualFocus();
                status.setText("Ручной фокус недоступен. Коснитесь бирки для автофокуса");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private ListenableFuture<Void> clearManualFocus() {
        if (manualDistance == 0 || camera == null) return null;
        manualDistance = 0;
        focusDistance.setProgress(0);
        ++focusRequest;
        return Camera2CameraControl.from(camera.getCameraControl()).clearCaptureRequestOptions();
    }

    private void bindCamera() {
        int generation = ++cameraGeneration;
        updateMacroControls();
        torchButton.setEnabled(false);
        if (camera != null) camera.getCameraInfo().getCameraState().removeObservers(this);
        camera = null;
        try {
            if (analysis != null) analysis.clearAnalyzer();
            provider.unbindAll();
            int rotation = viewfinder.getDisplay() == null
                    ? Surface.ROTATION_0 : viewfinder.getDisplay().getRotation();
            Preview.Builder previewBuilder = new Preview.Builder().setTargetRotation(rotation);
            ImageAnalysis.Builder analysisBuilder = new ImageAnalysis.Builder().setTargetRotation(rotation)
                    .setResolutionSelector(new ResolutionSelector.Builder()
                            .setResolutionStrategy(new ResolutionStrategy(
                                    new Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST);
            configure(new Camera2Interop.Extender<>(previewBuilder));
            configure(new Camera2Interop.Extender<>(analysisBuilder));
            Preview preview = previewBuilder.build();
            preview.setSurfaceProvider(viewfinder.getSurfaceProvider());
            analysis = analysisBuilder.build();
            camera = provider.bindToLifecycle(this, lens.selector(), preview, analysis);
            analysis.setAnalyzer(analyzer, frame -> scan(frame, generation));
            torchButton.setEnabled(camera.getCameraInfo().hasFlashUnit());
            if (!photoBusy) status.setText(R.string.scan_aim_camera);
            focusOnPreview = closeUp;
            focusWhenReady();
            camera.getCameraInfo().getCameraState().observe(this, state -> {
                if (state.getError() != null
                        && state.getError().getCode() == CameraState.ERROR_STREAM_CONFIG) showCameraError();
            });
        } catch (RuntimeException e) {
            showCameraError();
        }
    }

    private void configure(Camera2Interop.Extender<?> extender) {
        if (Build.VERSION.SDK_INT >= 28 && lens.physicalId() != null) {
            extender.setPhysicalCameraId(lens.physicalId());
        }
    }

    private void showCameraError() {
        torchButton.setEnabled(false);
        status.setText(lenses.size() > 1
                ? "Этот модуль недоступен. Выберите другую камеру."
                : getString(R.string.scan_camera_unavailable));
    }

    private void focusAt(float x, float y) {
        if (camera == null || photoBusy) return;
        var cleared = clearManualFocus();
        var active = camera;
        int request = ++focusRequest;
        if (cleared != null) {
            cleared.addListener(() -> {
                if (active == camera && request == focusRequest && !isDestroyed() && !photoBusy) {
                    autofocus(active, request, x, y);
                }
            }, ContextCompat.getMainExecutor(this));
        } else {
            autofocus(active, request, x, y);
        }
    }

    private void autofocus(Camera active, int request, float x, float y) {
        if (closeUp && lens.nearFocus() == 0f) {
            status.setText("У модуля фиксированный фокус. Меняйте расстояние до бирки");
            return;
        }
        var point = viewfinder.getMeteringPointFactory().createPoint(x, y);
        var action = new FocusMeteringAction.Builder(point).build();
        var result = active.getCameraControl().startFocusAndMetering(action);
        if (!closeUp) return;
        status.setText("Фокусировка на бирке…");
        result.addListener(() -> {
            if (active != camera || request != focusRequest || !closeUp || photoBusy || isDestroyed()) return;
            try {
                if (result.get().isFocusSuccessful()) {
                    status.setText("Фокус наведён. Удерживайте бирку в кадре");
                    return;
                }
            } catch (Exception ignored) {
                // A fixed-focus lens or an interrupted autofocus request cannot lock focus.
            }
            status.setText(supportsManualFocus()
                    ? "Отодвиньте телефон или настройте резкость ползунком"
                    : "Отодвиньте телефон и коснитесь бирки снова");
        }, ContextCompat.getMainExecutor(this));
    }

    private void requestSystemCamera() {
        if (photoBusy || captureName != null) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) launchSystemCamera();
        else capturePermission.launch(Manifest.permission.CAMERA);
    }

    private void launchSystemCamera() {
        if (photoBusy || captureName != null) return;
        try {
            File directory = new File(getCacheDir(), "scan-captures");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cache unavailable");
            File photo = File.createTempFile("label-", ".jpg", directory);
            captureName = photo.getName();
            captureButton.setEnabled(false);
            if (provider != null) {
                ++cameraGeneration;
                if (analysis != null) analysis.clearAnalyzer();
                if (camera != null) camera.getCameraInfo().getCameraState().removeObservers(this);
                camera = null;
                provider.unbindAll();
            }
            systemCamera.launch(captureUri(photo));
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException | IOException e) {
            discardCapture();
            captureButton.setEnabled(true);
            resumeLiveCamera();
            status.setText("Не удалось открыть штатную камеру. Можно выбрать фото из галереи");
        }
    }

    private void captureFinished(boolean saved) {
        captureButton.setEnabled(true);
        if (captureName == null) return;
        File photo = captureFile(captureName);
        if (saved && photo.length() > 0) {
            photoSelected(captureUri(photo));
        } else {
            discardCapture();
            resumeLiveCamera();
            if (saved) status.setText("Камера не сохранила снимок");
        }
    }

    private void resumeLiveCamera() {
        if (!photoOnly && camera == null && provider != null && lens != null) bindCamera();
    }

    private Uri captureUri(File photo) {
        return FileProvider.getUriForFile(this, getPackageName() + ".photos", photo);
    }

    private File captureFile(String name) {
        return new File(new File(getCacheDir(), "scan-captures"), name);
    }

    private void discardCapture() {
        if (captureName != null) captureFile(captureName).delete();
        captureName = null;
    }

    private void openPhotoPicker() {
        try {
            photoPicker.launch("image/*");
        } catch (ActivityNotFoundException e) {
            status.setText("Не удалось открыть список фотографий");
        }
    }

    private void photoSelected(Uri uri) {
        if (uri == null) return;
        pendingPhoto = uri;
        photoBusy = true;
        ++focusRequest;
        photoButton.setEnabled(false);
        captureButton.setEnabled(false);
        resultsButton.setEnabled(false);
        status.setText("Читаем штрихкоды на фото…");
        analyzer.execute(() -> {
            try {
                var results = decoder.readPhoto(getContentResolver(), uri);
                runOnUiThread(() -> photoFinished(results, false));
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> photoFinished(Collections.emptyList(), true));
            }
        });
    }

    private void photoFinished(List<BarcodeReader.Result> results, boolean failed) {
        if (isFinishing() || isDestroyed()) return;
        pendingPhoto = null;
        boolean captured = captureName != null;
        discardCapture();
        photoBusy = false;
        captureButton.setEnabled(true);
        photoButton.setEnabled(true);
        if (captured) resumeLiveCamera();
        if (!failed && !results.isEmpty()) {
            found.clear();
            collectResults(results);
            updateResults();
            if (!found.isEmpty()) {
                status.setText("Выберите код, найденный на фото");
                chooseCode();
                return;
            }
        }
        updateResults();
        status.setText(failed ? "Не удалось открыть фотографию" : "Штрихкоды не найдены. Попробуйте снимок, где этикетка крупнее");
    }

    private boolean collectResults(List<BarcodeReader.Result> results) {
        boolean changed = false;
        for (BarcodeReader.Result result : results) {
            if (found.size() >= BarcodeDecoder.MAX_CODES) break;
            String value = result.getText();
            if (value != null && !value.isEmpty()) changed |= found.add(new Code(value, result.getFormat().name()));
        }
        return changed;
    }

    private void chooseCode() {
        if (found.isEmpty()) {
            return;
        }
        choosing = true;
        List<Code> options = new ArrayList<>(found);
        String[] descriptions = new String[options.size()];
        for (int i = 0; i < descriptions.length; i++) {
            Code code = options.get(i);
            descriptions[i] = code.format().replace('_', ' ') + "\n" + code.value();
        }
        new AlertDialog.Builder(this).setTitle("Какой код вставить?")
                .setItems(descriptions, (dialog, index) -> {
                    Code code = options.get(index);
                    setResult(RESULT_OK, new Intent().putExtra(CODE, code.value()).putExtra(FORMAT, code.format()));
                    finish();
                })
                .setNeutralButton("Очистить список", (dialog, which) -> {
                    found.clear();
                    updateResults();
                })
                .setNegativeButton("Продолжить сканирование", null)
                .setOnDismissListener(dialog -> choosing = false)
                .show();
    }

    private void updateResults() {
        resultsButton.setText(getString(R.string.scan_choose_code_count, found.size()));
        resultsButton.setEnabled(!photoBusy && !found.isEmpty());
    }

    private void scan(ImageProxy frame, int generation) {
        try {
            if (choosing || photoBusy || generation != cameraGeneration) return;
            List<BarcodeReader.Result> decoded = decoder.read(frame);
            if (decoded.isEmpty()) return;
            runOnUiThread(() -> {
                if (choosing || photoBusy || isFinishing() || isDestroyed() || generation != cameraGeneration) return;
                if (collectResults(decoded)) updateResults();
            });
        } finally {
            frame.close();
        }
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    private void restore(Bundle state) {
        restoredLens = state.getString("lens");
        pendingPhoto = state.getParcelable("pendingPhoto");
        captureName = state.getString("captureName");
        manualDistance = state.getInt("manualDistance");
        closeUp = state.getBoolean("closeUp");
        var values = state.getStringArrayList("values");
        var formats = state.getStringArrayList("formats");
        if (values != null && formats != null) {
            for (int i = 0; i < Math.min(values.size(), formats.size()); i++) {
                found.add(new Code(values.get(i), formats.get(i)));
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("lens", lens == null ? restoredLens : lens.key());
        state.putParcelable("pendingPhoto", pendingPhoto);
        state.putString("captureName", captureName);
        state.putInt("manualDistance", manualDistance);
        state.putBoolean("closeUp", closeUp);
        var values = new ArrayList<String>(found.size());
        var formats = new ArrayList<String>(found.size());
        for (Code code : found) {
            values.add(code.value());
            formats.add(code.format());
        }
        state.putStringArrayList("values", values);
        state.putStringArrayList("formats", formats);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (analysis != null) analysis.clearAnalyzer();
        if (isFinishing() && captureName != null) {
            File photo = captureFile(captureName);
            analyzer.execute(photo::delete);
        }
        analyzer.shutdown();
        super.onDestroy();
    }
}
