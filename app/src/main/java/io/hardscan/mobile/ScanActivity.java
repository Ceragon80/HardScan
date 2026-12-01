package io.hardscan.mobile;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.os.Build;
import android.os.Bundle;
import android.util.Size;
import android.view.MotionEvent;
import android.view.Surface;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2Interop;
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

import java.util.ArrayList;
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

    private final ExecutorService analyzer = Executors.newSingleThreadExecutor();
    private static final int MAX_CODES = 32;

    private record Code(String value, String format) {}

    private final Set<Code> found = new LinkedHashSet<>();
    private volatile int cameraGeneration;
    private volatile boolean choosing;
    private final BarcodeReader decoder = BarcodeDecoder.create();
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
    private String previousLens;
    private String restoredLens;
    private boolean closeUp;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        if (state != null) restore(state);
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
        Ui.insets(controls, false);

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
        LinearLayout selection = new LinearLayout(this);
        controls.addView(selection);
        resultsButton = addButton(selection, "", this::chooseCode);
        updateResults();
        lensButton.setEnabled(false);
        closeUpButton.setEnabled(false);
        torchButton.setEnabled(false);
        setContentView(root);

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
                bindCamera();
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
                        if (closeUp) previousLens = selected.key();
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
        if (lens == null) return;
        closeUp = !closeUp;
        if (closeUp) {
            previousLens = lens.key();
            if (lens.rear()) {
                for (ScanLens option : lenses) {
                    if (option.rear() && (option.nearFocus() > lens.nearFocus()
                            || option.nearFocus() == lens.nearFocus() && option.macroFocus() && !lens.macroFocus())) {
                        lens = option;
                    }
                }
            }
        } else {
            ScanLens previous = lensByKey(previousLens);
            if (previous != null) lens = previous;
            previousLens = null;
        }
        bindCamera();
    }

    private void bindCamera() {
        int generation = ++cameraGeneration;
        closeUpButton.setText(closeUp ? "Макро ✓" : "Макро");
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
                                    closeUp ? new Size(1920, 1080) : new Size(1280, 720),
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
            if (closeUp && lens.physicalId() == null && !lens.macroFocus()) {
                var zoom = camera.getCameraInfo().getZoomState().getValue();
                if (zoom != null) camera.getCameraControl().setZoomRatio(Math.min(1.5f, zoom.getMaxZoomRatio()));
            }
            status.setText(closeUp ? "Поднесите мелкую бирку и коснитесь её для фокусировки" : getString(R.string.scan_aim_camera));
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
        if (closeUp && lens.macroFocus()) {
            extender.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_MACRO);
        }
    }

    private void showCameraError() {
        torchButton.setEnabled(false);
        status.setText(lenses.size() > 1
                ? "Этот модуль недоступен. Выберите другую камеру."
                : getString(R.string.scan_camera_unavailable));
    }

    private void focusAt(float x, float y) {
        if (camera == null) return;
        var point = viewfinder.getMeteringPointFactory().createPoint(x, y);
        var action = new FocusMeteringAction.Builder(point).build();
        var control = camera.getCameraControl();
        control.startFocusAndMetering(action);
    }

    private void chooseCode() {
        if (found.isEmpty()) return;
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
        resultsButton.setEnabled(!found.isEmpty());
    }

    private void scan(ImageProxy frame, int generation) {
        try {
            if (choosing || generation != cameraGeneration) return;
            List<BarcodeReader.Result> decoded = decoder.read(frame);
            if (decoded.isEmpty()) return;
            runOnUiThread(() -> {
                if (choosing || isFinishing() || isDestroyed() || generation != cameraGeneration) return;
                boolean changed = false;
                for (BarcodeReader.Result result : decoded) {
                    if (found.size() >= MAX_CODES) break;
                    String value = result.getText();
                    if (value != null && !value.isEmpty()) {
                        changed |= found.add(new Code(value, result.getFormat().name()));
                    }
                }
                if (changed) updateResults();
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
        previousLens = state.getString("previousLens");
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
        state.putString("previousLens", previousLens);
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
        analyzer.shutdown();
        super.onDestroy();
    }
}
