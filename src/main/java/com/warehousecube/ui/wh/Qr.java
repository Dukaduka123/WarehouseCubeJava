package com.warehousecube.ui.wh;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.Map;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;

/** A text as a QR code: black on white in both themes, with the quiet border a camera needs. */
public final class Qr {
    private Qr() {
    }

    /** The squares of the code, border included: {@code true} is black. Null when the text cannot be written as a code. */
    public static BitMatrix matrix(String text) {
        try {
            return new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 4, EncodeHintType.CHARACTER_SET, "UTF-8"));
        } catch (WriterException | RuntimeException e) {
            return null;
        }
    }

    /** The code as a picture about {@code size} pixels wide (a whole number of pixels for every square); null when there is none. */
    public static WritableImage image(String text, int size) {
        BitMatrix m = matrix(text);
        if (m == null) {
            return null;
        }
        int scale = Math.max(1, size / m.getWidth());
        WritableImage image = new WritableImage(m.getWidth() * scale, m.getHeight() * scale);
        PixelWriter out = image.getPixelWriter();
        for (int y = 0; y < m.getHeight() * scale; y++) {
            for (int x = 0; x < m.getWidth() * scale; x++) {
                out.setArgb(x, y, m.get(x / scale, y / scale) ? 0xff000000 : 0xffffffff);
            }
        }
        return image;
    }
}
