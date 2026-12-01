package io.hardscan.mobile;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.EnumMap;
import java.util.EnumSet;

final class BarcodeDecoder {
    private static final EnumSet<BarcodeFormat> MATRIX_FORMATS = EnumSet.of(
            BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC,
            BarcodeFormat.PDF_417, BarcodeFormat.MAXICODE);
    private static final EnumSet<BarcodeFormat> LINEAR_FORMATS = EnumSet.of(
            BarcodeFormat.CODABAR, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93,
            BarcodeFormat.CODE_128, BarcodeFormat.EAN_8, BarcodeFormat.EAN_13,
            BarcodeFormat.ITF, BarcodeFormat.RSS_14, BarcodeFormat.RSS_EXPANDED,
            BarcodeFormat.UPC_A, BarcodeFormat.UPC_E);

    private final MultiFormatReader matrixReader = reader(MATRIX_FORMATS);
    private final MultiFormatReader linearReader = reader(LINEAR_FORMATS);

    Result decode(byte[] pixels, int width, int height) {
        LuminanceSource source = new CameraLuminance(pixels, width, height);
        LuminanceSource inverted = source.invert();
        // Check both polarities for 2D codes before accepting matches from individual rows.
        Result result = read(matrixReader, source);
        if (result == null) result = read(matrixReader, inverted);
        if (result == null) result = read(linearReader, source);
        if (result == null) result = read(linearReader, inverted);
        return result;
    }

    private static MultiFormatReader reader(EnumSet<BarcodeFormat> formats) {
        var hints = new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, true);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        MultiFormatReader reader = new MultiFormatReader();
        reader.setHints(hints);
        return reader;
    }

    private static Result read(MultiFormatReader reader, LuminanceSource source) {
        try {
            return reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(source)));
        } catch (NotFoundException e) {
            return null;
        } finally {
            reader.reset();
        }
    }
}
