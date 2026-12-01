package io.hardscan.mobile;

import zxingcpp.BarcodeReader;

final class BarcodeDecoder {
    private BarcodeDecoder() {}

    static BarcodeReader create() {
        var reader = new BarcodeReader();
        var options = reader.getOptions();
        options.setTryHarder(true);
        options.setTryRotate(true);
        options.setTryInvert(true);
        options.setTryDownscale(true);
        options.setTextMode(BarcodeReader.TextMode.PLAIN);
        options.setMaxNumberOfSymbols(32);
        return reader;
    }
}
