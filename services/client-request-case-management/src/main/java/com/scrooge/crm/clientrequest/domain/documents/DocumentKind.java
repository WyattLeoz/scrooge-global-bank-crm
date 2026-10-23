package com.scrooge.crm.clientrequest.domain.documents;

/** What a document is, as the extraction model reads it. */
public enum DocumentKind {
    ID_CARD,
    PASSPORT,
    UTILITY_BILL,
    BANK_STATEMENT,
    CARD_STATEMENT,
    TELCO_STATEMENT,
    TENANCY_AGREEMENT,
    MARRIAGE_CERTIFICATE,
    DEED_POLL,
    OTHER,
    /** Not a document the model could read: a logo, a blank page, an unreadable scan. */
    UNREADABLE;

    public boolean identity() {
        return this == ID_CARD || this == PASSPORT;
    }

    /** Accepted as proof of a new address: dated, addressed to the client. */
    public boolean addressProof() {
        return this == UTILITY_BILL || this == BANK_STATEMENT || this == CARD_STATEMENT || this == TELCO_STATEMENT
            || this == TENANCY_AGREEMENT;
    }

    public boolean nameChangeProof() {
        return this == MARRIAGE_CERTIFICATE || this == DEED_POLL;
    }

    /** Lists transactions, so it can show a disputed one. */
    public boolean accountStatement() {
        return this == BANK_STATEMENT || this == CARD_STATEMENT;
    }

    public String label() {
        return switch (this) {
            case ID_CARD -> "an identity card";
            case PASSPORT -> "a passport";
            case UTILITY_BILL -> "a utility bill";
            case BANK_STATEMENT -> "a bank statement";
            case CARD_STATEMENT -> "a card statement";
            case TELCO_STATEMENT -> "a telco bill";
            case TENANCY_AGREEMENT -> "a tenancy agreement";
            case MARRIAGE_CERTIFICATE -> "a marriage certificate";
            case DEED_POLL -> "a deed poll";
            case OTHER -> "another kind of document";
            case UNREADABLE -> "not a readable document";
        };
    }
}
