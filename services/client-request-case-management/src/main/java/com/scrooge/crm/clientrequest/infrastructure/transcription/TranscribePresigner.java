package com.scrooge.crm.clientrequest.infrastructure.transcription;

import com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort.LiveSession;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;

/**
 * A Signature Version 4 query-signed address for Amazon Transcribe's WebSocket streaming endpoint, as its developer
 * guide describes ("Setting up a WebSocket stream"): a GET of {@code /stream-transcription-websocket} on port 8443,
 * signed for the {@code transcribe} service with only the host header and an empty payload. Pure.
 */
final class TranscribePresigner {

    static final Duration EXPIRES = Duration.ofMinutes(5);
    private static final String PATH = "/stream-transcription-websocket";
    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String SERVICE = "transcribe";
    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final String EMPTY_PAYLOAD_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private TranscribePresigner() {
    }

    static LiveSession presign(AwsCredentials credentials, String region, String languageCode, int sampleRate, Instant now) {
        String host = "transcribestreaming." + region + ".amazonaws.com:8443";
        String date = DATE.format(now);
        String scope = date + "/" + region + "/" + SERVICE + "/aws4_request";

        Map<String, String> query = new TreeMap<>();
        query.put("X-Amz-Algorithm", ALGORITHM);
        query.put("X-Amz-Credential", credentials.accessKeyId() + "/" + scope);
        query.put("X-Amz-Date", AMZ_DATE.format(now));
        query.put("X-Amz-Expires", String.valueOf(EXPIRES.toSeconds()));
        query.put("X-Amz-SignedHeaders", "host");
        if (credentials instanceof AwsSessionCredentials session) {
            query.put("X-Amz-Security-Token", session.sessionToken());
        }
        query.put("language-code", languageCode);
        query.put("media-encoding", "pcm");
        query.put("sample-rate", String.valueOf(sampleRate));
        String canonicalQuery = query.entrySet().stream()
            .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
            .collect(Collectors.joining("&"));

        String canonicalRequest = String.join("\n", "GET", PATH, canonicalQuery, "host:" + host + "\n", "host", EMPTY_PAYLOAD_SHA256);
        String stringToSign = String.join("\n", ALGORITHM, AMZ_DATE.format(now), scope, hex(sha256(canonicalRequest)));
        byte[] key = hmac(hmac(hmac(hmac(("AWS4" + credentials.secretAccessKey()).getBytes(StandardCharsets.UTF_8), date), region),
            SERVICE), "aws4_request");
        String signature = hex(hmac(key, stringToSign));

        String url = "wss://" + host + PATH + "?" + canonicalQuery + "&X-Amz-Signature=" + signature;
        return new LiveSession(url, languageCode, sampleRate, now.plus(EXPIRES));
    }

    /** RFC 3986: everything but unreserved characters is percent-encoded, as SigV4 requires. */
    static String encode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
                out.append(c);
            } else {
                out.append('%').append(String.format("%02X", b & 0xff));
            }
        }
        return out.toString();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
