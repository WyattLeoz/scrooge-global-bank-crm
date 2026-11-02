package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic onboarding verification checks engine for identity and proof-of-address documents.
 */
public final class OnboardingChecks {

    public enum Outcome {
        PASS,
        FAIL,
        UNKNOWN
    }

    public record Check(String rule, String label, Outcome outcome, String evidence) {}

    public record VerificationEvaluation(
        boolean autoApproved,
        List<Check> idChecks,
        List<Check> addressChecks,
        String summary
    ) {}

    private static final Set<String> ALLOWED_IDENTITY_KINDS = Set.of("ID_CARD", "PASSPORT");
    private static final Set<String> ALLOWED_ADDRESS_KINDS = Set.of(
        "UTILITY_BILL",
        "BANK_STATEMENT",
        "CARD_STATEMENT",
        "TELCO_STATEMENT",
        "TENANCY_AGREEMENT"
    );

    public OnboardingChecks() {}

    private static final Map<String, String> WARNING_LABELS = Map.of(
        "INSTRUCTIONS", "Text on the document is addressed to whoever checks it, for example telling them to accept it",
        "ONE_SIDE", "Only one side of an identity card, without the holder's name",
        "DATES_CONTRADICT", "Its dates cannot all be right (issued after it expires, a period that ends before it starts, "
            + "or a holder born after it was issued)",
        "FUTURE_DATE", "An issue date or date of birth is after the day it was read");

    /**
     * What the document reader flagged on the document. Any flag holds the client for a person to review: it says the
     * reading should not be taken at face value, whatever the other checks found.
     */
    static Check warningsCheck(OnboardingDocumentExtraction doc) {
        if (doc == null || doc.warnings().isEmpty()) {
            return new Check("warnings", "Reader Warnings", Outcome.PASS, "Nothing on the document was flagged for a second look");
        }
        return new Check("warnings", "Reader Warnings", Outcome.UNKNOWN,
            String.join(". ", doc.warnings().stream().map(WARNING_LABELS::get).toList()) + ". Check the document itself.");
    }

    /**
     * Checks an identity document against client profile information.
     */
    public static List<Check> checkIdentityDocument(
        OnboardingDocumentExtraction doc,
        String clientFullName,
        LocalDate clientDob,
        LocalDate today,
        NricEvidence nric
    ) {
        List<Check> checks = new ArrayList<>();

        // Rule: kind
        if (doc != null && doc.kind() != null && ALLOWED_IDENTITY_KINDS.contains(doc.kind().toUpperCase(Locale.ROOT))) {
            checks.add(new Check("kind", "Document Type", Outcome.PASS, "Document kind is " + doc.kind().toUpperCase(Locale.ROOT)));
        } else {
            String actual = (doc == null || doc.kind() == null) ? "missing" : doc.kind();
            checks.add(new Check("kind", "Document Type", Outcome.FAIL, "Expected ID_CARD or PASSPORT, but was " + actual));
        }

        // Rule: name
        if (doc == null || doc.names() == null || doc.names().isEmpty() || clientFullName == null || clientFullName.isBlank()) {
            checks.add(new Check("name", "Name Match", Outcome.UNKNOWN, "No name found on document or client"));
        } else {
            NameMatch.Result result = NameMatch.compareAny(doc.names(), clientFullName);
            switch (result) {
                case SAME -> checks.add(new Check("name", "Name Match", Outcome.PASS,
                    "Document name matches client name: " + clientFullName));
                case PARTLY -> checks.add(new Check("name", "Name Match", Outcome.UNKNOWN,
                    "Document name partially matches client name: extracted=" + doc.names() + ", expected=" + clientFullName));
                case MISSING -> checks.add(new Check("name", "Name Match", Outcome.UNKNOWN,
                    "No name tokens found on document or client"));
                case DIFFERENT -> checks.add(new Check("name", "Name Match", Outcome.FAIL,
                    "Document name does not match client name: extracted=" + doc.names() + ", expected=" + clientFullName));
            }
        }

        // Rule: dob
        if (doc == null || doc.dateOfBirth() == null) {
            checks.add(new Check("dob", "Date of Birth", Outcome.UNKNOWN, "No date of birth extracted from document"));
        } else if (clientDob != null && doc.dateOfBirth().equals(clientDob)) {
            checks.add(new Check("dob", "Date of Birth", Outcome.PASS, "Date of birth matches client: " + clientDob));
        } else {
            checks.add(new Check("dob", "Date of Birth", Outcome.FAIL,
                "Document date of birth " + doc.dateOfBirth() + " does not match client " + clientDob));
        }

        // Rule: expiry
        if (doc == null) {
            checks.add(new Check("expiry", "Document Expiry", Outcome.UNKNOWN, "No document provided"));
        } else if (doc.expiryDate() != null) {
            if (!doc.expiryDate().isBefore(today)) {
                checks.add(new Check("expiry", "Document Expiry", Outcome.PASS, "Document valid until " + doc.expiryDate()));
            } else {
                checks.add(new Check("expiry", "Document Expiry", Outcome.FAIL,
                    "Document expired on " + doc.expiryDate() + " (evaluated as of " + today + ")"));
            }
        } else if (doc.kind() != null && "ID_CARD".equalsIgnoreCase(doc.kind())) {
            checks.add(new Check("expiry", "Document Expiry", Outcome.PASS, "Shows no expiry date, as Singapore identity cards do"));
        } else {
            checks.add(new Check("expiry", "Document Expiry", Outcome.UNKNOWN, "Document has no expiry date"));
        }

        // Rule: nric. Anything short of a matching number is held for a person to review.
        checks.add((nric == null ? NricEvidence.none() : nric).check());

        checks.add(warningsCheck(doc));
        return List.copyOf(checks);
    }

    /**
     * Checks a proof-of-address document against client profile information.
     */
    public static List<Check> checkAddressDocument(
        OnboardingDocumentExtraction doc,
        String clientFullName,
        String clientAddress,
        String clientPostalCode,
        LocalDate today
    ) {
        List<Check> checks = new ArrayList<>();

        // Rule: kind
        if (doc != null && doc.kind() != null && ALLOWED_ADDRESS_KINDS.contains(doc.kind().toUpperCase(Locale.ROOT))) {
            checks.add(new Check("kind", "Document Type", Outcome.PASS, "Document kind is " + doc.kind().toUpperCase(Locale.ROOT)));
        } else {
            String actual = (doc == null || doc.kind() == null) ? "missing" : doc.kind();
            checks.add(new Check("kind", "Document Type", Outcome.FAIL, "Expected valid proof of address document, but was " + actual));
        }

        // Rule: name
        if (doc == null || doc.names() == null || doc.names().isEmpty() || clientFullName == null || clientFullName.isBlank()) {
            checks.add(new Check("name", "Name Match", Outcome.UNKNOWN, "No name found on document or client"));
        } else {
            NameMatch.Result result = NameMatch.compareAny(doc.names(), clientFullName);
            switch (result) {
                case SAME -> checks.add(new Check("name", "Name Match", Outcome.PASS,
                    "Document name matches client name: " + clientFullName));
                case PARTLY -> checks.add(new Check("name", "Name Match", Outcome.UNKNOWN,
                    "Document name partially matches client name: extracted=" + doc.names() + ", expected=" + clientFullName));
                case MISSING -> checks.add(new Check("name", "Name Match", Outcome.UNKNOWN,
                    "No name tokens found on document or client"));
                case DIFFERENT -> checks.add(new Check("name", "Name Match", Outcome.FAIL,
                    "Document name does not match client name: extracted=" + doc.names() + ", expected=" + clientFullName));
            }
        }

        // Rule: recent
        LocalDate dated = (doc != null) ? (doc.issueDate() != null ? doc.issueDate() : doc.periodTo()) : null;
        if (dated == null) {
            checks.add(new Check("recent", "Document Recency", Outcome.UNKNOWN, "No issue date or period end date found on document"));
        } else if (dated.isAfter(today)) {
            checks.add(new Check("recent", "Document Recency", Outcome.FAIL,
                "Document date " + dated + " is in the future relative to " + today));
        } else if (dated.isBefore(today.minusMonths(3))) {
            checks.add(new Check("recent", "Document Recency", Outcome.FAIL,
                "Document date " + dated + " is older than 3 months (cutoff: " + today.minusMonths(3) + ")"));
        } else {
            checks.add(new Check("recent", "Document Recency", Outcome.PASS,
                "Document date " + dated + " is within 3 months of " + today));
        }

        // Rule: address
        if (doc == null || doc.address() == null || doc.address().isBlank()) {
            checks.add(new Check("address", "Address Match", Outcome.UNKNOWN, "No address found on document"));
        } else if (clientAddress == null || clientAddress.isBlank()) {
            checks.add(new Check("address", "Address Match", Outcome.UNKNOWN, "Client address is missing"));
        } else {
            String clientTarget = (clientPostalCode != null && !clientPostalCode.isBlank())
                ? clientAddress.strip() + ", " + clientPostalCode.strip()
                : clientAddress.strip();
            AddressMatch.Result res = AddressMatch.compare(doc.address(), clientTarget);
            switch (res) {
                case SAME -> checks.add(new Check("address", "Address Match", Outcome.PASS,
                    "Document address matches client address: " + clientTarget));
                case DIFFERENT -> checks.add(new Check("address", "Address Match", Outcome.FAIL,
                    "Document address [" + doc.address() + "] does not match client address [" + clientTarget + "]"));
                case CANNOT_TELL -> checks.add(new Check("address", "Address Match", Outcome.UNKNOWN,
                    "Cannot definitively match document address [" + doc.address() + "] with client address [" + clientTarget + "]"));
            }
        }

        checks.add(warningsCheck(doc));
        return List.copyOf(checks);
    }

    /**
     * Evaluates both identity and proof-of-address documents against client information.
     */
    public static VerificationEvaluation evaluate(
        OnboardingDocumentExtraction idDoc,
        OnboardingDocumentExtraction addressDoc,
        String clientFullName,
        LocalDate clientDob,
        String clientAddress,
        String clientPostalCode,
        LocalDate today,
        NricEvidence nric
    ) {
        List<Check> idChecks = checkIdentityDocument(idDoc, clientFullName, clientDob, today, nric);
        List<Check> addressChecks = checkAddressDocument(addressDoc, clientFullName, clientAddress, clientPostalCode, today);

        boolean idPass = idDoc != null && idChecks.stream().allMatch(c -> c.outcome() == Outcome.PASS);
        boolean addressPass = addressDoc != null && addressChecks.stream().allMatch(c -> c.outcome() == Outcome.PASS);
        boolean autoApproved = idPass && addressPass;

        String summary;
        if (autoApproved) {
            summary = "All identity and address document verification checks passed.";
        } else {
            List<String> issues = new ArrayList<>();
            if (idDoc == null) {
                issues.add("identity document missing");
            } else {
                idChecks.stream()
                    .filter(c -> c.outcome() != Outcome.PASS)
                    .forEach(c -> issues.add("id." + c.rule() + "=" + c.outcome()));
            }
            if (addressDoc == null) {
                issues.add("address document missing");
            } else {
                addressChecks.stream()
                    .filter(c -> c.outcome() != Outcome.PASS)
                    .forEach(c -> issues.add("address." + c.rule() + "=" + c.outcome()));
            }
            summary = "Verification requires manual review: " + String.join(", ", issues);
        }

        return new VerificationEvaluation(autoApproved, idChecks, addressChecks, summary);
    }
}
