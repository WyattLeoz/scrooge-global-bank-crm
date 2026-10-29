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
    List<RequirementCode> stillNeeded,
    List<RequirementCode> givenInEmail,
    List<String> findings,
    List<String> transactions,
    List<String> pastCases,
    List<RequirementCode> givenInMeeting,
    List<String> meetingLines,
    String callDate
) {

    ReplyFacts(RequestCategory category, String addressAs, String subject, String latestClientEmail, List<RequirementCode> stillNeeded,
               List<RequirementCode> givenInEmail, List<String> findings, List<String> transactions, List<String> pastCases) {
        this(category, addressAs, subject, latestClientEmail, stillNeeded, givenInEmail, findings, transactions, pastCases,
            List.of(), List.of(), null);
    }

    static final int MAX_TRANSACTIONS = 10;
    /**
     * Wording that plainly answers a checklist item, so the draft does not ask for it again. Kept narrow on
     * purpose: anything less plain stays on the list, and the model is told to skip it if answered.
     */
    private static final java.util.Map<RequirementCode, java.util.regex.Pattern> ANSWERED_BY = java.util.Map.of(
        RequirementCode.DISPUTE_REASON, java.util.regex.Pattern.compile("(?i)((charge|charged|took|deducted|debited|billed)\\b.{0,40}?"
            + "\\b(twice|two times|2 times|double)\\b|两次|double[- ]?charged|duplicate (charge|transaction|payment)"
            + "|(did not|didn't|didnt|never) (make|made|authori[sz]e)|not (made|authori[sz]ed) by me|unauthori[sz]ed"
            + "|failed\\b.{0,80}?\\b(deducted|debited|charged|taken|left my account|went out)"
            + "|(deducted|debited|charged)\\b.{0,60}?\\bfailed)"),
        RequirementCode.CARD_STATUS, java.util.regex.Pattern.compile("(?i)(card ((is|was|remains|still) )*(with me|w/? me"
            + "|in my (wallet|hand|possession|pocket))"
            + "|still (have|got) (my|the) card|(lost|misplaced) my (debit |credit )?card"
            + "|my (debit |credit )?card (is|was|got|has been) (lost|stolen)|stolen card)"));
    static final int MAX_EMAIL_CHARS = 3000;
    private static final java.time.ZoneId SINGAPORE = java.time.ZoneId.of("Asia/Singapore");
    private static final java.time.format.DateTimeFormatter DAY =
        java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH);
    private static final java.time.format.DateTimeFormatter MONTH =
        java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH);

    static ReplyFacts from(CaseDetail detail, CaseContext context) {
        RequestCase requestCase = detail.view().requestCase();
        String latest = detail.messages().stream()
            .filter(m -> m.direction() == CaseMessage.Direction.INBOUND)
            .max(Comparator.comparing(CaseMessage::occurredAt))
            .map(CaseMessage::bodyText)
            .orElse(requestCase.details());
        List<RequirementCode> open = detail.requirements().stream()
            .filter(r -> r.status() == RequirementStatus.PENDING)
            .sorted(Comparator.comparingInt(CaseRequirement::position))
            .map(CaseRequirement::code)
            .toList();
        // The checklist stays as it is for the agent; the draft just does not ask again for what the email gave.
        List<RequirementCode> given = open.stream().filter(code -> answeredBy(code, latest)).toList();
        List<RequirementCode> notGiven = open.stream().filter(code -> !given.contains(code)).toList();
        // The same for a kept meeting statement: the agent still ticks the checklist, the draft just does not ask again.
        Set<RequirementCode> saidInMeeting = context.meetings().stream().flatMap(n -> n.facts().statements().stream())
            .flatMap(statement -> statement.type().requirement().stream()).collect(Collectors.toSet());
        List<RequirementCode> givenInMeeting = notGiven.stream().filter(saidInMeeting::contains).toList();
        List<RequirementCode> pending = notGiven.stream().filter(code -> !givenInMeeting.contains(code)).toList();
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
            pending, given, findings, transactions, pastCases, givenInMeeting, meetingLines(context),
            context.meetings().isEmpty() ? null : DAY.format(context.meetings().getFirst().startedAt().atZone(SINGAPORE)));
    }

    /** What the stored meeting notes say, as short lines: when, the summary, and what the agent said they would do. */
    private static List<String> meetingLines(CaseContext context) {
        List<String> lines = new ArrayList<>();
        context.meetings().forEach(note -> {
            String day = DAY.format(note.startedAt().atZone(SINGAPORE));
            lines.add("Call on " + day + ": " + note.summary());
            note.facts().agentCommitments().forEach(commitment -> lines.add("On the call on " + day + " the agent said they would: " + commitment));
        });
        return lines;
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

    static boolean answeredBy(RequirementCode code, String email) {
        var pattern = ANSWERED_BY.get(code);
        return pattern != null && email != null && pattern.matcher(email).find();
    }

    /** One line per fact, for the agent to check the draft against. */
    List<String> summary() {
        List<String> lines = new ArrayList<>();
        stillNeeded.forEach(code -> lines.add("Still needed: " + code.label()));
        givenInEmail.forEach(code -> lines.add("Given in the email, not asked again: " + code.label()));
        givenInMeeting.forEach(code -> lines.add("Said in the meeting, not asked again: " + code.label()));
        lines.addAll(meetingLines);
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
            case IDENTITY_DOCUMENT -> "a copy of your government-issued photo ID (front and back) or passport";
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
