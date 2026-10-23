package com.scrooge.crm.clientrequest.domain.documents;

/** A coarse grouping of {@link DocumentKind}, kept for the lake's document_readings table. */
public enum DocumentType {
    IDENTITY,
    ADDRESS_PROOF,
    STATEMENT,
    OTHER;

    static DocumentType of(DocumentKind kind) {
        if (kind.identity()) return IDENTITY;
        if (kind.accountStatement()) return STATEMENT;
        if (kind.addressProof()) return ADDRESS_PROOF;
        return OTHER;
    }
}
