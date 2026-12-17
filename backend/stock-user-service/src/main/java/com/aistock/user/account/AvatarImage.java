package com.aistock.user.account;

import com.aistock.common.BusinessException;
import java.awt.Color;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.http.HttpStatus;

final class AvatarImage {
    private static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_DIMENSION = 4096;
    private static final int THUMBNAIL_SIZE = 192;

    private AvatarImage() {}

    static byte[] normalize(String encoded) {
        if (encoded.length() > (MAX_BYTES + 2) / 3 * 4) throw invalid();
        try {
            byte[] original = Base64.getDecoder().decode(encoded);
            if (original.length == 0 || original.length > MAX_BYTES) throw invalid();
            return encodeJpeg(readSquare(original));
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException malformed) {
            throw invalid();
        }
    }

    private static BufferedImage readSquare(byte[] original) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(original))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"PNG".equalsIgnoreCase(format) && !"JPEG".equalsIgnoreCase(format)) throw invalid();
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION) throw invalid();

                int side = Math.min(width, height);
                var settings = reader.getDefaultReadParam();
                settings.setSourceRegion(new Rectangle((width - side) / 2, (height - side) / 2, side, side));
                int step = Math.max(1, side / (2 * THUMBNAIL_SIZE));
                settings.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, settings);
            } finally {
                reader.dispose();
            }
        }
    }

    private static byte[] encodeJpeg(BufferedImage source) throws IOException {
        var thumbnail = new BufferedImage(THUMBNAIL_SIZE, THUMBNAIL_SIZE, BufferedImage.TYPE_INT_RGB);
        var graphics = thumbnail.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, THUMBNAIL_SIZE, THUMBNAIL_SIZE, Color.WHITE, null);
        } finally {
            graphics.dispose();
        }

        var result = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(result)) {
            if (!ImageIO.write(thumbnail, "jpeg", output)) throw new IOException("JPEG writer unavailable");
        }
        return result.toByteArray();
    }

    private static BusinessException invalid() {
        return new BusinessException("AVATAR_INVALID", "请选择有效的 JPG 或 PNG 图片，大小不超过 512 KB，宽高不超过 4096 像素", HttpStatus.BAD_REQUEST);
    }
}
