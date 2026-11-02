package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.Locale;

/** What the document reader found where an NRIC/FIN would be printed on an identity document. */
public enum IdentityNumberStatus {
    /** A well-formed NRIC/FIN with the right check letter. */
    READ,
    /** None: a passport, the back of a card, an unreadable file, or a reader that predates the check. */
    NOT_FOUND,
    /** Something NRIC-shaped whose check letter is wrong: misread, or not a genuine card. */
    INVALID_CHECKSUM;

    /** The reader's status, with anything missing or unknown treated as nothing found. */
    public static IdentityNumberStatus fromReader(String value) {
        if (value == null || value.isBlank()) {
            return NOT_FOUND;
        }
        try {
            return valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return NOT_FOUND;
        }
    }
}
