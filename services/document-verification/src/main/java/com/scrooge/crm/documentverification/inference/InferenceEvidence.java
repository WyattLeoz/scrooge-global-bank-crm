package com.scrooge.crm.documentverification.inference;

import com.scrooge.crm.documentverification.application.ImagePolicy;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;

public record InferenceEvidence(Map<String,Object> summary, byte[] mask) {
    public static InferenceEvidence validate(Map<String,Object> output, int width, int height,
                                             String expectedVersion, String expectedHash, boolean development) {
        if (!"1".equals(output.get("contractVersion")) || !expectedVersion.equals(output.get("modelVersion"))
            || !expectedHash.equals(output.get("checkpointSha256")) || !"png-base64".equals(output.get("maskEncoding"))
            || !"flagged".equals(output.get("maskWhiteMeans")) || number(output,"width") != width || number(output,"height") != height
            || number(output,"threshold") != .5 || (!development && Boolean.TRUE.equals(output.get("simulated"))))
            throw new IllegalArgumentException("Unexpected model output contract");
        for (var key : new String[]{"maxTamperingScore", "flaggedFraction"}) {
            double score = number(output, key);
            if (score < 0 || score > 1) throw new IllegalArgumentException("Invalid model score");
        }
        if (!development && !"81e025ab7a17f392f612f9d6ae4ae1dfafad7c6c".equals(output.get("sourceRevision")))
            throw new IllegalArgumentException("Unexpected model source");
        Object encoded = output.get("maskPngBase64");
        if (!(encoded instanceof String value) || value.length() > ImagePolicy.MAX_BYTES * 4L / 3 + 4)
            throw new IllegalArgumentException("Invalid mask size");
        byte[] mask = Base64.getDecoder().decode(value);
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(mask))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Invalid mask image");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if (!reader.getFormatName().equalsIgnoreCase("PNG") || reader.getWidth(0) != width || reader.getHeight(0) != height)
                    throw new IllegalArgumentException("Mask dimensions do not match original");
                var image = reader.read(0);
                long count = 0;
                for (int y=0; y<height; y++) for (int x=0; x<width; x++) {
                    int pixel = image.getRGB(x,y);
                    if (pixel != 0xff000000 && pixel != 0xffffffff) throw new IllegalArgumentException("Mask is not binary");
                    if (pixel == 0xffffffff) count++;
                }
                if (Math.abs((double) count / ((long) width * height) - number(output,"flaggedFraction")) > 1e-7)
                    throw new IllegalArgumentException("Mask fraction mismatch");
            } finally { reader.dispose(); }
        } catch (Exception error) { throw new IllegalArgumentException("Invalid inference mask", error); }
        var summary = new LinkedHashMap<String,Object>(output);
        summary.remove("maskPngBase64"); summary.put("maskAvailable", true); summary.put("reviewRequired", true);
        return new InferenceEvidence(summary, mask);
    }
    private static double number(Map<String,Object> output, String key) {
        if (!(output.get(key) instanceof Number number) || !Double.isFinite(number.doubleValue()))
            throw new IllegalArgumentException("Invalid numeric model value");
        return number.doubleValue();
    }
}
