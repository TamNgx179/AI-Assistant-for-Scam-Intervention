package com.scamintervention.platform.features.chat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import org.springframework.http.HttpStatus;

import com.scamintervention.platform.common.web.ApiException;

/**
 * Turns a chat picture into what is stored (P18): only JPEG or PNG up to {@link #MAX_BYTES} and
 * {@link #MAX_SIDE} pixels a side (checked from the header before decoding), scaled to at most
 * {@link #MAX_OUT} pixels on the long side and written as a new JPEG. Nothing of the original file
 * survives, so EXIF data such as GPS position is dropped.
 */
final class ChatImages {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_SIDE = 8192;
    static final int MAX_OUT = 1280;
    private static final float QUALITY = 0.82f;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    record Image(byte[] jpeg, int width, int height) {
    }

    private ChatImages() {
    }

    static Image normalize(byte[] input) {
        if (input == null || input.length == 0 || input.length > MAX_BYTES || !(isJpeg(input) || isPng(input))) {
            throw invalid();
        }
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(input))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw invalid();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
                    throw invalid();
                }
                BufferedImage scaled = scale(reader.read(0), width, height);
                return new Image(encode(scaled), scaled.getWidth(), scaled.getHeight());
            } finally {
                reader.dispose();
            }
        } catch (ApiException rejected) {
            throw rejected;
        } catch (IOException | RuntimeException unreadable) {
            throw invalid();
        }
    }

    private static BufferedImage scale(BufferedImage source, int width, int height) {
        double factor = Math.min(1.0, (double) MAX_OUT / Math.max(width, height));
        int w = Math.max(1, (int) Math.round(width * factor));
        int h = Math.max(1, (int) Math.round(height * factor));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE); // transparent PNG pixels become white, not black
            g.fillRect(0, 0, w, h);
            g.drawImage(source, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] encode(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static boolean isJpeg(byte[] b) {
        return b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    private static boolean isPng(byte[] b) {
        if (b.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (b[i] != PNG_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "CHAT_IMAGE_INVALID",
                "Choose a JPEG or PNG picture up to 5 MB and 8192 pixels a side.");
    }
}
