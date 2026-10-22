package com.scrooge.crm.clientrequest.domain.drafting;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.Observation;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** The facts a reply may use, gathered once so the prompt, the template and the agent see the same ones. */
record ReplyFacts(
    RequestCategory category,
    String addressAs,
    String subject,
    String latestClientEmail,
    List<String> stillNeeded,
    List<String> stillNeededLabels,
    List<String> findings,
    List<String> transactions,
    List<String> pastCases
) {

    static final int MAX_TRANSACTIONS = 10;
    static final int MAX_EMAIL_CHARS = 3000;
    private static final java.time.ZoneId SINGAPORE = java.time.ZoneId.of("Asia/Singapore");
    private static final java.time.format.DateTimeFormatter MONTH =
        java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH);

    static ReplyFacts from(CaseDetail detail, CaseContext context) {
        RequestCase requestCase = detail.view().requestCase();
        String latest = detail.messages().stream()
            .filter(m -> m.direction() == CaseMessage.Direction.INBOUND)
            .max(Comparator.comparing(CaseMessage::occurredAt))
            .map(CaseMessage::bodyText)
            .orElse(requestCase.details());
        List<RequirementCode> pending = detail.requirements().stream()
            .filter(r -> r.status() == RequirementStatus.PENDING)
            .sorted(Comparator.comparingInt(CaseRequirement::position))
            .map(CaseRequirement::code)
            .toList();
        List<Observation> relevant = relevantTo(requestCase.category(), context.observations());
        List<String> findings = relevant.stream().map(Observation::summary).toList();
        Set<UUID> pointedAt = relevant.stream().flatMap(o -> o.transactionIds().stream()).collect(Collectors.toSet());
        List<String> transactions = context.relevantTransactions().stream()
            .filter(t -> requestCase.category() == RequestCategory.TRANSACTION_DISPUTE || pointedAt.contains(t.transactionId()))
            .limit(MAX_TRANSACTIONS)
            .map(t -> "%s | %s | %s | %s".formatted(TransactionInsights.minute(t.occurredAt()), t.type(),
                TransactionInsights.money(t.amount()), t.status()))
            .toList();
        // No case numbers: they are internal, and a model given them will quote them to the client.
        List<String> pastCases = context.pastCases().stream()
            .map(c -> "%s, %s, opened %s".formatted(label(c.category()), c.status().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                MONTH.format(c.createdAt().atZone(SINGAPORE))))
            .toList();
        // Client Management's first name when available; otherwise the whole name on the case, since its
        // first word may be a family name (Tan Wei Ming).
        String name = context.records() != null && context.records().profile().firstName() != null
            ? context.records().profile().firstName()
            : blankToNull(requestCase.clientName());
        return new ReplyFacts(requestCase.category(), name, requestCase.subject(), truncate(latest),
            pending.stream().map(ReplyFacts::askClientFor).toList(), pending.stream().map(RequirementCode::label).toList(),
            findings, transactions, pastCases);
    }

    /**
     * Findings that belong in this reply. The card shows the agent every finding, but a reply about
     * a new address must not mention an unrelated duplicate charge. A dispute keeps the findings on
     * the amounts the client wrote about, or every finding when they named no amount; any other
     * request keeps only the amounts the client wrote about.
     */
    static List<Observation> relevantTo(RequestCategory category, List<Observation> observations) {
        Set<UUID> mentioned = observations.stream()
            .filter(o -> o.kind() == Observation.Kind.AMOUNT_MENTIONED)
            .flatMap(o -> o.transactionIds().stream())
            .collect(Collectors.toSet());
        if (category != RequestCategory.TRANSACTION_DISPUTE) {
            return observations.stream().filter(o -> o.kind() == Observation.Kind.AMOUNT_MENTIONED).toList();
        }
        if (mentioned.isEmpty()) {
            return observations;
        }
        return observations.stream()
            .filter(o -> o.kind() == Observation.Kind.AMOUNT_MENTIONED || o.transactionIds().stream().anyMatch(mentioned::contains))
            .toList();
    }

    /** One line per fact, for the agent to check the draft against. */
    List<String> summary() {
        List<String> lines = new ArrayList<>();
        stillNeededLabels.forEach(item -> lines.add("Still needed: " + item));
        lines.addAll(findings);
        if (!transactions.isEmpty()) {
            lines.add(transactions.size() + " recent or matching transactions");
        }
        if (!pastCases.isEmpty()) {
            lines.add(pastCases.size() + " earlier case" + (pastCases.size() == 1 ? "" : "s") + " for this client");
        }
        return lines;
    }

    static String label(RequestCategory category) {
        return switch (category) {
            case PERSONAL_DETAILS_CHANGE -> "Personal details change";
            case TRANSACTION_DISPUTE -> "Transaction dispute";
            case GENERAL_ENQUIRY -> "General enquiry";
        };
    }

    /** A checklist item as the client should read it; the checklist's own wording is for the agent. */
    static String askClientFor(RequirementCode code) {
        return switch (code) {
            case NEW_DETAILS_STATED -> "the details you would like to change and their new values";
            case IDENTITY_DOCUMENT -> "a copy of your NRIC (front and back) or passport";
            case PROOF_OF_NEW_DETAILS -> "proof of the new details, such as a utility bill or tenancy agreement from the last "
                + "3 months for a new address, or a marriage certificate or deed poll for a new name";
            case TRANSACTION_DETAILS -> "the date, amount and merchant of each transaction you are disputing";
            case STATEMENT -> "the statement showing the transaction";
            case DISPUTE_REASON -> "why you are disputing it, for example not recognised, wrong amount, charged twice, "
                + "or goods or services not received";
            case CARD_STATUS -> "whether your card is lost, stolen or still with you";
        };
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        String stripped = text.strip();
        return stripped.length() <= MAX_EMAIL_CHARS ? stripped : stripped.substring(0, MAX_EMAIL_CHARS) + " [...]";
    }
}
