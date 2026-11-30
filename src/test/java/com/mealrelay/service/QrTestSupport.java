package com.mealrelay.service;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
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

    /** The text encoded in the QR image. */
    static String decode(String pngDataUri) throws IOException, NotFoundException {
        LuminanceSource source = new BufferedImageLuminanceSource(image(pngDataUri));
        return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }

    /** The token at the end of a handover link. */
    static String tokenOf(String link) {
        return link.substring(Math.max(link.lastIndexOf('/'), link.lastIndexOf('#')) + 1);
    }
}
