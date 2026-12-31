package in.gowelmart.gpscamera;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.util.Collections;

/** Reads a QR code out of one camera picture (NV21: the first w*h bytes are the brightness). */
final class Code {
    // two ways of telling dark from light take turns, and now and then a light code on a dark ground is tried
    static String read(byte[] d, int w, int h, int n) {
        int s = Math.min(w, h);
        LuminanceSource l = new PlanarYUVLuminanceSource(d, w, h, (w - s) / 2, (h - s) / 2, s, s, false);
        if (n % 6 == 5) l = l.invert();
        try {
            return new QRCodeReader().decode(new BinaryBitmap(n % 2 == 0 ? new HybridBinarizer(l) : new GlobalHistogramBinarizer(l)), Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
        } catch (ReaderException | RuntimeException e) { return null; }
    }
}
