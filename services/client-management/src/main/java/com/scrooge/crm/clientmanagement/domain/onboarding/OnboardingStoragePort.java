package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.time.Duration;
import java.util.Optional;

public interface OnboardingStoragePort {

    void store(String key, byte[] content, String mimeType);

    Optional<byte[]> fetch(String key);

    String presignedGetUrl(String key, Duration ttl);
}
