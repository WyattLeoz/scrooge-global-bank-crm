package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.time.Duration;
import java.util.Optional;

public interface OnboardingStoragePort {

    void store(String key, byte[] content, String mimeType);

    Optional<byte[]> fetch(String key);

    String presignedGetUrl(String key, Duration ttl);

    /**
     * Permanently deletes every object under {@code prefix}, every stored version included (the bucket is
     * versioned, so a plain delete would only hide them). Nothing to delete is not an error; a failure
     * throws, so an erasure never reports success with files left behind.
     */
    void deleteAll(String prefix);
}
