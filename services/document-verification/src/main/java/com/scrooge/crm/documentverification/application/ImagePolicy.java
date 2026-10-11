package com.scrooge.crm.documentverification.application;

import com.scrooge.crm.documentverification.api.ApiFailure;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

@Component
public class ImagePolicy {
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public record Image(byte[] bytes, String contentType, int width, int height, String sha256) {}
    public Image validate(byte[] bytes, String declaredType) {
        if (bytes.length == 0) throw new ApiFailure(400, "Empty image");
        if (bytes.length > MAX_BYTES) throw new ApiFailure(413, "Image byte limit exceeded");
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ApiFailure(415, "Expected a JPEG or PNG image");
            var reader = readers.next();
            try {
                reader.setInput(input);
                String format = reader.getFormatName();
                String type = format.equalsIgnoreCase("JPEG") ? "image/jpeg" : format.equalsIgnoreCase("PNG") ? "image/png" : "";
                if (type.isEmpty() || !type.equals(declaredType)) throw new ApiFailure(415, "Image type does not match JPEG/PNG bytes");
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (Math.min(width, height) < 64 || Math.max(width, height) > 4096 || (long) width * height > 4_000_000)
                    throw new ApiFailure(413, "Image dimensions exceed supported limits");
                if (type.equals("image/png") && animatedPng(bytes)) throw new ApiFailure(415, "Animated images are unsupported");
                if (reader.getNumImages(true) != 1 || reader.read(0) == null) throw new ApiFailure(415, "Expected one decodable image");
                return new Image(bytes, type, width, height, hash(bytes));
            } finally { reader.dispose(); }
        } catch (ApiFailure error) { throw error; }
        catch (Exception error) { throw new ApiFailure(415, "Invalid image"); }
    }
    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }
    private boolean animatedPng(byte[] bytes) {
        int offset = 8;
        while (offset + 12 <= bytes.length) {
            long length = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, offset, 4).getInt());
            if (length > bytes.length - offset - 12L) throw new ApiFailure(415, "Invalid PNG chunks");
            String chunk = new String(bytes, offset + 4, 4, StandardCharsets.US_ASCII);
            if (chunk.equals("acTL")) return true;
            offset += (int) length + 12;
        }
        return false;
    }
}
