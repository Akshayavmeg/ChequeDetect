package com.massmutual.cheque.storage;

import com.massmutual.cheque.exception.InvalidUploadException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.stereotype.Component;

/**
 * Server-side upload checks based on the file's real bytes. The client-supplied Content-Type and
 * filename are never trusted.
 *
 * <p>JPEG/PNG: magic bytes, then a real decode (with a pixel cap against decompression bombs).
 * PDF: BASIC check only (header + %%EOF trailer). This is NOT complete PDF security validation:
 * it does not parse the structure or reject embedded scripts/links. A PDF is stored, never
 * rendered or executed by the backend.
 */
@Component
public class UploadValidator {

    static final long MAX_PIXELS = 50_000_000L;

    public enum Kind {
        JPEG("jpg", "image/jpeg"),
        PNG("png", "image/png"),
        PDF("pdf", "application/pdf");

        public final String extension;
        public final String contentType;

        Kind(String extension, String contentType) {
            this.extension = extension;
            this.contentType = contentType;
        }
    }

    /** @throws InvalidUploadException if the bytes are not an acceptable JPEG, PNG or PDF */
    public Kind validate(byte[] data) {
        if (data.length == 0) {
            throw new InvalidUploadException("INVALID_FILE", "The file is empty.");
        }
        Kind kind = detect(data);
        if (kind == null) {
            throw new InvalidUploadException(
                    "UNSUPPORTED_FILE_TYPE", "Only JPEG, PNG and PDF files are accepted.");
        }
        if (kind == Kind.PDF) {
            checkPdfTrailer(data);
        } else {
            checkImageDecodes(data);
        }
        return kind;
    }

    private static Kind detect(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return Kind.JPEG;
        }
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        if (d.length >= 8 && startsWith(d, png)) {
            return Kind.PNG;
        }
        if (d.length >= 5 && startsWith(d, "%PDF-".getBytes(StandardCharsets.US_ASCII))) {
            return Kind.PDF;
        }
        return null;
    }

    private static boolean startsWith(byte[] d, byte[] prefix) {
        for (int i = 0; i < prefix.length; i++) {
            if (d[i] != prefix[i]) return false;
        }
        return true;
    }

    private static void checkPdfTrailer(byte[] d) {
        int from = Math.max(0, d.length - 1024);
        String tail = new String(d, from, d.length - from, StandardCharsets.ISO_8859_1);
        if (!tail.contains("%%EOF")) {
            throw new InvalidUploadException("INVALID_FILE", "The PDF appears to be incomplete or corrupted.");
        }
    }

    private static void checkImageDecodes(byte[] d) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(d))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw corrupted();
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= 0 || pixels > MAX_PIXELS) {
                    throw new InvalidUploadException("INVALID_FILE", "The image dimensions are not acceptable.");
                }
                BufferedImage img = reader.read(0);
                if (img == null) throw corrupted();
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof InvalidUploadException iue) throw iue;
            throw corrupted();
        }
    }

    private static InvalidUploadException corrupted() {
        return new InvalidUploadException("INVALID_FILE", "The image is corrupted or cannot be read.");
    }
}
