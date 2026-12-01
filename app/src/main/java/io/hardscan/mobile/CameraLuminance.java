package io.hardscan.mobile;

import com.google.zxing.LuminanceSource;

final class CameraLuminance extends LuminanceSource {
    private final byte[] pixels;

    CameraLuminance(byte[] pixels, int width, int height) {
        super(width, height);
        this.pixels = pixels;
    }

    @Override public byte[] getRow(int y, byte[] row) {
        int width = getWidth();
        if (y < 0 || y >= getHeight()) throw new IllegalArgumentException("Invalid row: " + y);
        if (row == null || row.length < width) row = new byte[width];
        System.arraycopy(pixels, y * width, row, 0, width);
        return row;
    }

    @Override public byte[] getMatrix() {
        // ZXing may invert the returned array in place.
        return pixels.clone();
    }

    @Override public boolean isRotateSupported() {
        return true;
    }

    @Override public LuminanceSource rotateCounterClockwise() {
        int width = getWidth();
        int height = getHeight();
        byte[] rotated = new byte[pixels.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                rotated[(width - 1 - x) * height + y] = pixels[y * width + x];
            }
        }
        return new CameraLuminance(rotated, height, width);
    }
}
