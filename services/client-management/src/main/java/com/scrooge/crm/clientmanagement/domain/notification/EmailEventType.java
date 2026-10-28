package com.scrooge.crm.clientmanagement.domain.notification;

/**
 * Notification categories carried by the consolidated email outbox.
 *
 * <p>The {@code ACCOUNT_*} values are recorded by the ported account notification intents and are
 * mapped onto the same delivery path as the client notifications, so delivery is not duplicated.
 */
public enum EmailEventType {
    CLIENT_CREATED,
    VERIFICATION_CHANGED,
    PROFILE_UPDATED,
    CLIENT_DELETED,
    ACCOUNT_CREATED,
    ACCOUNT_DELETED,
    ONBOARDING_MAGIC_LINK
}
