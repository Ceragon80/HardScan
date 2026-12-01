package io.hardscan.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.pdf417.PDF417Writer;

import org.junit.Test;

public final class BarcodeDecoderTest {
    @Test
    public void invertedPdf417IsNotMistakenForLinearCode() throws Exception {
        String value = "HardScan-009";
        var symbol = new PDF417Writer().encode(value, BarcodeFormat.PDF_417, 280, 100);
        int border = 20;
        int width = symbol.getWidth() + 2 * border;
        int height = symbol.getHeight() + 2 * border;
        byte[] pixels = new byte[width * height];
        for (int y = 0; y < symbol.getHeight(); y++) {
            for (int x = 0; x < symbol.getWidth(); x++) {
                if (symbol.get(x, y)) pixels[(y + border) * width + x + border] = (byte) 255;
            }
        }

        var result = new BarcodeDecoder().decode(pixels, width, height);

        assertNotNull(result);
        assertEquals(BarcodeFormat.PDF_417, result.getBarcodeFormat());
        assertEquals(value, result.getText());
    }
}
