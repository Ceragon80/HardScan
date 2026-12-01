package io.hardscan.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import zxingcpp.BarcodeReader;

final class BarcodeDecoder {
    static final int MAX_CODES = 32;
    private static final int INVERTED_FRAME_INTERVAL = 3;

    private final BarcodeReader reader = standardReader();
    private final BarcodeReader invertedReader = standardReader();
    private Bitmap invertedBitmap;
    private int[] invertedPixels;
    private int frameNumber;

    BarcodeDecoder() {
        var options = invertedReader.getOptions();
        options.setTryInvert(false);
        // ZXing-C++ only tries inversion internally for QR, Data Matrix and Aztec.
        options.setFormats(EnumSet.of(BarcodeReader.Format.ALL_LINEAR, BarcodeReader.Format.PDF_417,
                BarcodeReader.Format.COMPACT_PDF_417, BarcodeReader.Format.MICRO_PDF_417,
                BarcodeReader.Format.MAXI_CODE));
    }

    List<BarcodeReader.Result> read(ImageProxy frame) {
        var results = reader.read(frame);
        if (frameNumber++ % INVERTED_FRAME_INTERVAL != 0 || results.size() >= MAX_CODES) return results;

        var plane = frame.getPlanes()[0];
        var inverted = readInverted(plane.getBuffer(), plane.getRowStride(), plane.getPixelStride(),
                frame.getCropRect(), frame.getImageInfo().getRotationDegrees());
        if (inverted.isEmpty()) return results;
        var combined = new ArrayList<BarcodeReader.Result>(results.size() + inverted.size());
        combined.addAll(results);
        combined.addAll(inverted);
        return combined;
    }

    List<BarcodeReader.Result> readInverted(ByteBuffer luminance, int rowStride, int pixelStride,
                                            Rect crop, int rotation) {
        int width = crop.width();
        int height = crop.height();
        if (invertedBitmap == null || invertedBitmap.getWidth() != width || invertedBitmap.getHeight() != height) {
            invertedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            invertedPixels = new int[width * height];
        }
        int firstPixel = luminance.position() + crop.top * rowStride + crop.left * pixelStride;
        for (int y = 0; y < height; y++) {
            int source = firstPixel + y * rowStride;
            int destination = y * width;
            for (int x = 0; x < width; x++) {
                int level = 255 - (luminance.get(source + x * pixelStride) & 255);
                invertedPixels[destination + x] = 0xff000000 | level * 0x010101;
            }
        }
        invertedBitmap.setPixels(invertedPixels, 0, width, 0, 0, width, height);
        return invertedReader.read(invertedBitmap, new Rect(), rotation);
    }

    static BarcodeReader standardReader() {
        var reader = new BarcodeReader();
        var options = reader.getOptions();
        options.setTryHarder(true);
        options.setTryRotate(true);
        options.setTryInvert(true);
        options.setTryDownscale(true);
        options.setTextMode(BarcodeReader.TextMode.PLAIN);
        options.setMaxNumberOfSymbols(MAX_CODES);
        return reader;
    }
}
