package io.hardscan.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;

import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import zxingcpp.BarcodeReader;

@RunWith(AndroidJUnit4.class)
public final class BarcodeDecoderTest {
    @Test
    public void findsLinearAndMatrixCodesInTheSameFrame() throws Exception {
        Bitmap frame = Bitmap.createBitmap(900, 700, Bitmap.Config.ARGB_8888);
        frame.eraseColor(Color.WHITE);
        var writer = new MultiFormatWriter();
        paint(frame, 60, 55, writer.encode("45010000001", BarcodeFormat.CODE_128, 330, 65), Color.BLACK);
        paint(frame, 60, 162, writer.encode("LOT-000001", BarcodeFormat.CODE_128, 330, 65), Color.BLACK);
        paint(frame, 60, 265, writer.encode("LOT-01", BarcodeFormat.PDF_417, 330, 120), Color.BLACK);
        paint(frame, 553, 90, writer.encode("MODULE-01", BarcodeFormat.DATA_MATRIX, 55, 55), Color.BLACK);
        paint(frame, 553, 240, writer.encode("MODULE-02", BarcodeFormat.DATA_MATRIX, 55, 55), Color.BLACK);

        var reader = BarcodeDecoder.standardReader();
        var expected = new HashSet<>(Arrays.asList(
                "45010000001", "LOT-000001", "LOT-01", "MODULE-01", "MODULE-02"));
        assertEquals(expected, readValues(reader, frame, 0));
        assertEquals(expected, readValues(reader, frame, 90));

        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertPhotoContents(frame, expected, new File(context.getFilesDir(), "photos"));
        assertPhotoContents(frame, expected, new File(context.getCacheDir(), "scan-captures"));
    }

    private static void assertPhotoContents(Bitmap frame, Set<String> expected, File directory) throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File photo = File.createTempFile("label", ".jpg", directory);
        try {
            try (var output = new FileOutputStream(photo)) {
                assertTrue(frame.compress(Bitmap.CompressFormat.JPEG, 90, output));
            }
            Set<String> imported = new HashSet<>();
            var uri = FileProvider.getUriForFile(context, context.getPackageName() + ".photos", photo);
            for (var code : new BarcodeDecoder().readPhoto(context.getContentResolver(), uri)) {
                imported.add(code.getText());
            }
            assertEquals(expected, imported);
        } finally {
            photo.delete();
        }
    }

    @Test
    public void readsInvertedPdf417() throws Exception {
        var symbol = new MultiFormatWriter().encode("HardScan-009", BarcodeFormat.PDF_417, 280, 100);
        int width = symbol.getWidth() + 40;
        int height = symbol.getHeight() + 40;
        int stride = width + 9;
        var luminance = ByteBuffer.allocate(stride * height);
        for (int y = 0; y < symbol.getHeight(); y++) {
            for (int x = 0; x < symbol.getWidth(); x++) {
                if (symbol.get(x, y)) luminance.put((y + 20) * stride + x + 20, (byte) 255);
            }
        }
        var results = new BarcodeDecoder().readInverted(luminance, stride, 1, new Rect(0, 0, width, height), 0);
        assertTrue(results.stream().anyMatch(result -> result.getFormat() == BarcodeReader.Format.PDF_417
                && "HardScan-009".equals(result.getText())));
    }

    @Test
    public void macroPickerOrdersRearModulesByReportedCloseFocus() {
        int rear = CameraCharacteristics.LENS_FACING_BACK;
        var logical = new ScanLens("0", null, "Задняя камера", rear, 5f, true, true);
        var near = new ScanLens("0", "2", "Модуль 2", rear, 20f, true, true);
        var unknown = new ScanLens("0", "3", "Модуль 3", rear, 25f, false, false);
        var front = new ScanLens("1", null, "Передняя камера",
                CameraCharacteristics.LENS_FACING_FRONT, 22f, true, true);
        assertEquals(Arrays.asList(near, logical, unknown),
                ScanLens.macroOptions(Arrays.asList(logical, front, unknown, near)));
        assertTrue(near.macroLabel().contains("см"));
        assertEquals(unknown.label(), unknown.macroLabel());
    }

    private static Set<String> readValues(BarcodeReader reader, Bitmap frame, int rotation) {
        Set<String> values = new HashSet<>();
        for (var code : reader.read(frame, new Rect(), rotation)) values.add(code.getText());
        return values;
    }

    private static void paint(Bitmap frame, int left, int top, BitMatrix symbol, int color) {
        for (int y = 0; y < symbol.getHeight(); y++) {
            for (int x = 0; x < symbol.getWidth(); x++) {
                if (symbol.get(x, y)) frame.setPixel(left + x, top + y, color);
            }
        }
    }
}
