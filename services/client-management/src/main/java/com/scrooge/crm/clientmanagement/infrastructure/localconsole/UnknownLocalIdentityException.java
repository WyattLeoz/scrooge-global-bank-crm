package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

/** Thrown when a local identity preset id is not in the allowlisted registry. */
public class UnknownLocalIdentityException extends RuntimeException {

    private final String presetId;

    public UnknownLocalIdentityException(String presetId) {
        super("Unknown local identity preset: " + presetId);
        this.presetId = presetId;
    }

    public String presetId() {
        return presetId;
    }
}
