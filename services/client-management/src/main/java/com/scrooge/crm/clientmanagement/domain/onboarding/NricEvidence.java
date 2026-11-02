package com.scrooge.crm.clientmanagement.domain.onboarding;

import com.scrooge.crm.clientmanagement.domain.client.Nric;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * The two NRIC/FINs the identity check compares, as index hashes and last 4 only: the one on the
 * client's record and the one the reader found on the identity document. Neither number is here.
 */
public record NricEvidence(
    String clientHmac,
    String clientLast4,
    IdentityNumberStatus documentStatus,
    String documentHmac,
    String documentLast4
) {

    /** Nothing to compare: no NRIC/FIN on the record and none read. */
    public static NricEvidence none() {
        return new NricEvidence(null, null, IdentityNumberStatus.NOT_FOUND, null, null);
    }

    OnboardingChecks.Check check() {
        String rule = "nric";
        String label = "NRIC/FIN Match";
        if (clientHmac == null) {
            return new OnboardingChecks.Check(rule, label, OnboardingChecks.Outcome.UNKNOWN,
                "No NRIC/FIN on the client's record");
        }
        if (documentStatus == IdentityNumberStatus.INVALID_CHECKSUM) {
            return new OnboardingChecks.Check(rule, label, OnboardingChecks.Outcome.UNKNOWN,
                "A number was read but its check letter is wrong: misread, or not a genuine card");
        }
        if (documentStatus != IdentityNumberStatus.READ || documentHmac == null) {
            return new OnboardingChecks.Check(rule, label, OnboardingChecks.Outcome.UNKNOWN,
                "No NRIC/FIN was read from the identity document (a passport, the back of a card, or unreadable)");
        }
        boolean same = MessageDigest.isEqual(
            clientHmac.getBytes(StandardCharsets.US_ASCII), documentHmac.getBytes(StandardCharsets.US_ASCII));
        if (same) {
            return new OnboardingChecks.Check(rule, label, OnboardingChecks.Outcome.PASS,
                Nric.mask(clientLast4) + " matches the client's record");
        }
        return new OnboardingChecks.Check(rule, label, OnboardingChecks.Outcome.FAIL,
            "The document shows " + Nric.mask(documentLast4) + ", the client's record " + Nric.mask(clientLast4));
    }
}
