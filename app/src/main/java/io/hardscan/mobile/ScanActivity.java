package io.hardscan.mobile;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.zxing.Result;

import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ScanActivity extends ComponentActivity {
    static final String CODE = "barcode";
    static final String FORMAT = "format";

    private final ExecutorService analyzer = Executors.newSingleThreadExecutor();
    private final AtomicBoolean finished = new AtomicBoolean();
    private final BarcodeDecoder decoder = new BarcodeDecoder();
    private PreviewView viewfinder;
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;
    private Camera camera;
    private Button lensButton;
    private Button torchButton;
    private TextView status;
    private int lens = CameraSelector.LENS_FACING_BACK;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        if (state != null) lens = state.getInt("lens", CameraSelector.LENS_FACING_BACK);
        FrameLayout root = new FrameLayout(this);
        viewfinder = new PreviewView(this);
        viewfinder.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        viewfinder.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        root.addView(viewfinder, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(16), dp(12), dp(16), dp(8));
        controls.setBackgroundColor(0xe60e141b);
        FrameLayout.LayoutParams overlay = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(controls, overlay);
        Ui.insets(controls, false);

        status = new TextView(this);
        status.setTextSize(16);
        status.setText(R.string.scan_aim_camera);
        controls.addView(status);

        LinearLayout buttons = new LinearLayout(this);
        controls.addView(buttons);
        addButton(buttons, "Назад", this::finish);
        lensButton = addButton(buttons, "Камера", () -> {
            lens = lens == CameraSelector.LENS_FACING_BACK
                    ? CameraSelector.LENS_FACING_FRONT : CameraSelector.LENS_FACING_BACK;
            bindCamera();
        });
        torchButton = addButton(buttons, "Фонарь", () -> {
            if (camera != null) {
                Integer current = camera.getCameraInfo().getTorchState().getValue();
                camera.getCameraControl().enableTorch(current == null || current == 0);
            }
        });
        lensButton.setEnabled(false);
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
                bindCamera();
            } catch (Exception e) {
                status.setText(R.string.scan_camera_unavailable);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindCamera() {
        try {
            boolean back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA);
            boolean front = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA);
            if (!back && !front) throw new IllegalStateException("Нет камеры");
            if (!back) lens = CameraSelector.LENS_FACING_FRONT;
            if (!front) lens = CameraSelector.LENS_FACING_BACK;

            if (analysis != null) analysis.clearAnalyzer();
            provider.unbindAll();
            int rotation = viewfinder.getDisplay() == null
                    ? Surface.ROTATION_0 : viewfinder.getDisplay().getRotation();
            Preview preview = new Preview.Builder().setTargetRotation(rotation).build();
            preview.setSurfaceProvider(viewfinder.getSurfaceProvider());
            analysis = new ImageAnalysis.Builder().setTargetRotation(rotation)
                    .setResolutionSelector(new ResolutionSelector.Builder()
                            .setResolutionStrategy(new ResolutionStrategy(new Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build();
            camera = provider.bindToLifecycle(this,
                    new CameraSelector.Builder().requireLensFacing(lens).build(), preview, analysis);
            analysis.setAnalyzer(analyzer, this::scan);
            lensButton.setEnabled(back && front);
            torchButton.setEnabled(camera.getCameraInfo().hasFlashUnit());
            status.setText(R.string.scan_aim_camera);
        } catch (Exception e) {
            camera = null;
            torchButton.setEnabled(false);
            status.setText(R.string.scan_camera_unavailable);
        }
    }

    private void scan(ImageProxy frame) {
        try {
            if (finished.get()) return;
            int width = frame.getWidth();
            int height = frame.getHeight();
            int rotation = frame.getImageInfo().getRotationDegrees();
            byte[] pixels = luminance(frame, rotation);
            boolean quarterTurn = rotation == 90 || rotation == 270;
            int scanWidth = quarterTurn ? height : width;
            int scanHeight = quarterTurn ? width : height;
            Result decoded = decoder.decode(pixels, scanWidth, scanHeight);
            if (decoded == null || decoded.getText().isEmpty() || !finished.compareAndSet(false, true)) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setResult(RESULT_OK, new Intent()
                        .putExtra(CODE, decoded.getText())
                        .putExtra(FORMAT, decoded.getBarcodeFormat().name()));
                finish();
            });
        } finally {
            frame.close();
        }
    }

    private static byte[] luminance(ImageProxy frame, int rotation) {
        ImageProxy.PlaneProxy plane = frame.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int offset = buffer.position();
        int width = frame.getWidth();
        int height = frame.getHeight();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        byte[] pixels = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = switch (rotation) {
                    case 90 -> x * height + height - 1 - y;
                    case 180 -> (height - 1 - y) * width + width - 1 - x;
                    case 270 -> (width - 1 - x) * height + y;
                    default -> y * width + x;
                };
                pixels[index] = buffer.get(offset + y * rowStride + x * pixelStride);
            }
        }
        return pixels;
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("lens", lens);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (analysis != null) analysis.clearAnalyzer();
        analyzer.shutdown();
        super.onDestroy();
    }
}
