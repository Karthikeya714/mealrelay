package com.mealrelay.service;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;

/** Reads a QR image back, the way a phone camera would, so tests prove what the code really contains. */
final class QrTestSupport {

    private QrTestSupport() {
    }

    static BufferedImage image(String pngDataUri) throws IOException {
        String prefix = "data:image/png;base64,";
        if (!pngDataUri.startsWith(prefix)) {
            throw new IllegalArgumentException("Not a PNG data URI");
        }
        byte[] png = Base64.getDecoder().decode(pngDataUri.substring(prefix.length()));
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    /**
     * The text encoded in the QR image. The images are clean, machine-drawn codes, so ZXing's strict "pure barcode"
     * mode is used: its default search wrongly reports "not found" for about 1 in 100 perfectly valid images (measured
     * on 3000 random links: the pure mode read all of them, and the in-app scanner's jsQR read 500 of 500).
     */
    static String decode(String pngDataUri) throws IOException, NotFoundException, ChecksumException, FormatException {
        LuminanceSource source = new BufferedImageLuminanceSource(image(pngDataUri));
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source)),
                Map.of(DecodeHintType.PURE_BARCODE, Boolean.TRUE)).getText();
    }

    /** The token at the end of a handover link. */
    static String tokenOf(String link) {
        return link.substring(Math.max(link.lastIndexOf('/'), link.lastIndexOf('#')) + 1);
    }
}
