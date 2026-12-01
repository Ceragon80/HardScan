package io.hardscan.mobile;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;
import androidx.exifinterface.media.ExifInterface;

import java.io.IOException;
import java.io.InputStream;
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
        return combine(results, inverted);
    }

    private static List<BarcodeReader.Result> combine(List<BarcodeReader.Result> results,
                                                       List<BarcodeReader.Result> inverted) {
        if (inverted.isEmpty()) return results;
        var combined = new ArrayList<BarcodeReader.Result>(results.size() + inverted.size());
        combined.addAll(results);
        combined.addAll(inverted);
        return combined;
    }

    List<BarcodeReader.Result> readPhoto(ContentResolver resolver, Uri uri) throws IOException {
        Bitmap image = loadPhoto(resolver, uri);
        try {
            var results = reader.read(image, new Rect(), 0);
            if (results.size() >= MAX_CODES) return results;
            int width = image.getWidth();
            int[] row = new int[width];
            for (int y = 0; y < image.getHeight(); y++) {
                image.getPixels(row, 0, width, 0, y, width, 1);
                for (int x = 0; x < width; x++) row[x] ^= 0x00ffffff;
                image.setPixels(row, 0, width, 0, y, width, 1);
            }
            return combine(results, invertedReader.read(image, new Rect(), 0));
        } finally {
            image.recycle();
        }
    }

    private static Bitmap loadPhoto(ContentResolver resolver, Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, info, source) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                double scale = photoScale(width, height);
                decoder.setMutableRequired(true);
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                if (scale < 1) decoder.setTargetSize(Math.max(1, (int) (width * scale)),
                        Math.max(1, (int) (height * scale)));
            });
        }
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = openPhoto(resolver, uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid image");
        double scale = photoScale(options.outWidth, options.outHeight);
        options.inJustDecodeBounds = false;
        options.inMutable = true;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inSampleSize = 1;
        while (options.inSampleSize < 1 / scale) options.inSampleSize *= 2;

        Matrix orientation = new Matrix();
        try (InputStream input = openPhoto(resolver, uri)) {
            var exif = new ExifInterface(input);
            if (exif.isFlipped()) orientation.postScale(-1f, 1f);
            orientation.postRotate(exif.getRotationDegrees());
        } catch (IOException ignored) {
            // Images without recognized EXIF data can still be decoded.
        }
        try (InputStream input = openPhoto(resolver, uri)) {
            Bitmap image = BitmapFactory.decodeStream(input, null, options);
            if (image == null) throw new IOException("Invalid image");
            if (orientation.isIdentity()) return image;
            Bitmap rotated = Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), orientation, false);
            if (rotated != image) image.recycle();
            if (rotated.isMutable()) return rotated;
            Bitmap mutable = rotated.copy(Bitmap.Config.ARGB_8888, true);
            rotated.recycle();
            if (mutable == null) throw new IOException("Image unavailable");
            return mutable;
        }
    }

    private static double photoScale(int width, int height) {
        return Math.min(1, Math.min(4096d / Math.max(width, height),
                Math.sqrt(8_000_000d / ((double) width * height))));
    }

    private static InputStream openPhoto(ContentResolver resolver, Uri uri) throws IOException {
        InputStream input = resolver.openInputStream(uri);
        if (input == null) throw new IOException("Image unavailable");
        return input;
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
