package com.aistock.user.account;

import com.aistock.common.BusinessException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AvatarImageTest {
    static String png(int width, int height) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", output);
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }

    @Test void normalizesImagesToSquareJpeg() throws Exception {
        var bytes = AvatarImage.normalize(png(800, 420));
        assertEquals(0xff, Byte.toUnsignedInt(bytes[0]));
        assertEquals(0xd8, Byte.toUnsignedInt(bytes[1]));
        var size = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(192, size.getWidth());
        assertEquals(192, size.getHeight());
    }

    @Test void rejectsInvalidFileAndRejectsLargeDimensionsBeforeDecoding() throws Exception {
        for (String bad : new String[]{"not base64!", "PHN2Zy8+", png(4097, 1), "A".repeat(700000)}) {
            assertEquals("AVATAR_INVALID", assertThrows(BusinessException.class, () -> AvatarImage.normalize(bad)).code());
        }
    }
}
