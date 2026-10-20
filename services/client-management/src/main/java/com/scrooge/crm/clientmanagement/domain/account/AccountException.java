package com.scrooge.crm.clientmanagement.domain.account;

/**
 * Ported account failure carrying the stable source reason code. Phase 2 maps these codes onto the
 * frozen Account problem responses; Phase 1 preserves the exact codes and messages.
 */
public class AccountException extends RuntimeException {

    private final String code;

    public AccountException(String code) {
        this(code, code);
    }

    public AccountException(String code, String message) {
        super(message);
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("account failure code is required");
        }
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static AccountException accountNotFound() {
        return new AccountException("account-not-found", "Account is unavailable");
    }

    public static AccountException clientNotFound() {
        return new AccountException("client-not-found", "Client is unavailable");
    }

    public static AccountException idempotencyConflict() {
        return new AccountException("idempotency-conflict",
            "Idempotency key was used for another request");
    }
}
