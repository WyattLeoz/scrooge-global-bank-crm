package com.scrooge.crm.documentverification.application;

import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.Authentication;

public final class Ports {
    private Ports() {}
    public interface Access { UUID authorize(Authentication authentication, UUID clientId, String action); }
    public interface Storage { void put(String key, byte[] bytes, String type); byte[] get(String key); }
    public interface Ocr { Map<String, Object> extract(byte[] image); }
    public interface Inference { Map<String, Object> analyze(byte[] image, String contentType); }
}
