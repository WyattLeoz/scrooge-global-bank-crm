package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Checks a document against a checklist item with fixed rules, from what the model read off it and the
 * case's facts. The same document and facts always give the same result, and each result says why. Nothing
 * here decides that a document is genuine: a forged bill can pass every check.
 */
public final class DocumentChecks {

    /** PASS and FAIL are decided; UNKNOWN means the document or the case does not say enough to tell. */
    public enum Outcome { PASS, FAIL, UNKNOWN }

    /** @param rule a stable code for the rule, @param label what it checks, @param evidence why it came out so */
    public record Check(String rule, String label, Outcome outcome, String evidence) {
    }

    /**
     * What the checks compare the document with.
     *
     * @param clientName      the client's name in Client Management, or null when their records are unavailable
     * @param disputedAmounts amounts the client's email mentions, for finding a disputed transaction
     * @param today           today in Singapore
     */
    public record Facts(String clientName, Set<BigDecimal> disputedAmounts, LocalDate today) {
        public Facts {
            disputedAmounts = disputedAmounts == null ? Set.of() : Set.copyOf(disputedAmounts);
        }
    }

    static final int RECENT_MONTHS = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private DocumentChecks() {
    }

    /** The checklist item a document of this kind is evidence for in a case of this category, if any. */
    public static Optional<RequirementCode> requirementFor(DocumentKind kind, RequestCategory category) {
        if (kind.identity() && category == RequestCategory.PERSONAL_DETAILS_CHANGE) return Optional.of(RequirementCode.IDENTITY_DOCUMENT);
        if ((kind.addressProof() || kind.nameChangeProof()) && category == RequestCategory.PERSONAL_DETAILS_CHANGE) {
            return Optional.of(RequirementCode.PROOF_OF_NEW_DETAILS);
        }
        if (kind.accountStatement() && category == RequestCategory.TRANSACTION_DISPUTE) return Optional.of(RequirementCode.STATEMENT);
        return Optional.empty();
    }

    /** The checks for this item; none for items no document can show (the reason for a dispute, say). */
    public static List<Check> check(RequirementCode requirement, Extraction doc, Facts facts) {
        List<Check> checks = new ArrayList<>();
        switch (requirement) {
            case IDENTITY_DOCUMENT -> {
                checks.add(kind(doc, DocumentKind::identity, "an identity card or passport"));
                checks.add(holder(doc, facts));
                checks.add(notExpired(doc, facts));
            }
            case PROOF_OF_NEW_DETAILS -> {
                // A marriage certificate or deed poll is proof of a new name; anything else is checked as proof of a new
                // address, unless the email asks only for a new name.
                boolean name = doc.kind().nameChangeProof() || (!blank(doc.requestedName()) && blank(doc.requestedAddress()));
                if (!name) {
                    checks.add(kind(doc, DocumentKind::addressProof, "a bill, statement or tenancy agreement"));
                    checks.add(holder(doc, facts));
                    checks.add(recent(doc, facts));
                    checks.add(newAddress(doc));
                } else {
                    checks.add(kind(doc, DocumentKind::nameChangeProof, "a marriage certificate or deed poll"));
                    if (doc.kind() == DocumentKind.MARRIAGE_CERTIFICATE) {
                        // A marriage certificate shows the names before the marriage, not the new one.
                        checks.add(party(doc, facts));
                        checks.add(spouseSurname(doc, facts));
                    } else {
                        checks.add(newName(doc));
                    }
                }
            }
            case STATEMENT -> {
                checks.add(kind(doc, DocumentKind::accountStatement, "a bank or card statement"));
                checks.add(holder(doc, facts));
                checks.add(disputedTransaction(doc, facts));
            }
            default -> {
            }
        }
        return List.copyOf(checks);
    }

    private static Check kind(Extraction doc, java.util.function.Predicate<DocumentKind> accepted, String wanted) {
        String label = "Is " + wanted;
        if (doc.kind() == DocumentKind.UNREADABLE) {
            return new Check("kind", label, Outcome.UNKNOWN, "The file could not be read as a document");
        }
        return accepted.test(doc.kind())
            ? new Check("kind", label, Outcome.PASS, "It is " + doc.kind().label() + issuedBy(doc))
            : new Check("kind", label, Outcome.FAIL, "It is " + doc.kind().label() + ", not " + wanted);
    }

    private static Check holder(Extraction doc, Facts facts) {
        String label = "In the client's name";
        if (facts.clientName() == null || facts.clientName().isBlank()) {
            return new Check("name", label, Outcome.UNKNOWN, "The client's records could not be loaded to compare with");
        }
        if (doc.names().isEmpty()) {
            return new Check("name", label, Outcome.UNKNOWN, "No name could be read on it");
        }
        NameMatch.Result best = NameMatch.Result.DIFFERENT;
        String closest = doc.names().getFirst();
        for (String name : doc.names()) {
            NameMatch.Result result = NameMatch.compare(name, facts.clientName());
            if (result == NameMatch.Result.SAME || (result == NameMatch.Result.PARTLY && best != NameMatch.Result.SAME)) {
                best = result;
                closest = name;
            }
        }
        String shown = "\"" + closest + "\"" + doc.where("names") + "; the client is " + facts.clientName();
        return switch (best) {
            case SAME -> new Check("name", label, Outcome.PASS, shown);
            case PARTLY -> new Check("name", label, Outcome.UNKNOWN, shown + ". One has a name the other does not");
            default -> new Check("name", label, Outcome.FAIL, shown);
        };
    }

    private static Check notExpired(Extraction doc, Facts facts) {
        String label = "Not expired";
        if (doc.expiryDate() == null) {
            return doc.kind() == DocumentKind.ID_CARD
                ? new Check("expiry", label, Outcome.PASS, "Shows no expiry date, as Singapore identity cards do")
                : new Check("expiry", label, Outcome.UNKNOWN, "No expiry date could be read");
        }
        String date = DAY.format(doc.expiryDate()) + doc.where("expiryDate");
        return doc.expiryDate().isBefore(facts.today())
            ? new Check("expiry", label, Outcome.FAIL, "Expired on " + date)
            : new Check("expiry", label, Outcome.PASS, "Expires on " + date);
    }

    private static Check recent(Extraction doc, Facts facts) {
        String label = "Dated within the last " + RECENT_MONTHS + " months";
        // A statement's date is the end of its period when no issue date is printed.
        LocalDate dated = doc.issueDate() != null ? doc.issueDate() : doc.periodTo();
        if (dated == null) {
            return new Check("recent", label, Outcome.UNKNOWN, "No date could be read");
        }
        String date = DAY.format(dated) + doc.where(doc.issueDate() != null ? "issueDate" : "periodTo");
        if (dated.isAfter(facts.today())) {
            return new Check("recent", label, Outcome.FAIL, "Dated " + date + ", which is in the future");
        }
        return dated.isBefore(facts.today().minusMonths(RECENT_MONTHS))
            ? new Check("recent", label, Outcome.FAIL, "Dated " + date + ", more than " + RECENT_MONTHS + " months ago")
            : new Check("recent", label, Outcome.PASS, "Dated " + date);
    }

    private static Check newAddress(Extraction doc) {
        String label = "Shows the new address the client asked for";
        if (blank(doc.requestedAddress())) {
            return new Check("address", label, Outcome.UNKNOWN, "The client's email does not give a new address to compare with");
        }
        if (blank(doc.address())) {
            return new Check("address", label, Outcome.UNKNOWN, "No address could be read on it");
        }
        String shown = "On the document: " + doc.address() + doc.where("address") + ". Asked for: " + doc.requestedAddress();
        return switch (AddressMatch.compare(doc.address(), doc.requestedAddress())) {
            case SAME -> new Check("address", label, Outcome.PASS, shown);
            case DIFFERENT -> new Check("address", label, Outcome.FAIL, shown);
            case CANNOT_TELL -> new Check("address", label, Outcome.UNKNOWN, shown + ". A postal code or unit number is missing");
        };
    }

    private static Check newName(Extraction doc) {
        String label = "Shows the new name the client asked for";
        if (blank(doc.requestedName())) {
            return new Check("new-name", label, Outcome.UNKNOWN, "The client's email does not say the new name");
        }
        for (String name : doc.names()) {
            if (NameMatch.compare(name, doc.requestedName()) == NameMatch.Result.SAME) {
                return new Check("new-name", label, Outcome.PASS, "\"" + name + "\"" + doc.where("names"));
            }
        }
        return doc.names().isEmpty()
            ? new Check("new-name", label, Outcome.UNKNOWN, "No name could be read on it")
            : new Check("new-name", label, Outcome.FAIL, "Names on it: " + String.join(", ", doc.names()) + ". Asked for: " + doc.requestedName());
    }

    private static Check party(Extraction doc, Facts facts) {
        String label = "Names the client as one of the couple";
        if (facts.clientName() == null || facts.clientName().isBlank()) {
            return new Check("party", label, Outcome.UNKNOWN, "The client's records could not be loaded to compare with");
        }
        for (String name : doc.names()) {
            if (NameMatch.compare(name, facts.clientName()) == NameMatch.Result.SAME) {
                return new Check("party", label, Outcome.PASS, "\"" + name + "\"" + doc.where("names"));
            }
        }
        return doc.names().isEmpty() ? new Check("party", label, Outcome.UNKNOWN, "No name could be read on it")
            : new Check("party", label, Outcome.FAIL, "Names on it: " + String.join(", ", doc.names()) + "; the client is " + facts.clientName());
    }

    /** The new name keeps the client's given names and takes the other party's surname. */
    private static Check spouseSurname(Extraction doc, Facts facts) {
        String label = "The new name takes the spouse's surname";
        if (blank(doc.requestedName())) {
            return new Check("spouse-surname", label, Outcome.UNKNOWN, "The client's email does not say the new name");
        }
        if (facts.clientName() == null || facts.clientName().isBlank() || doc.names().size() < 2) {
            return new Check("spouse-surname", label, Outcome.UNKNOWN, "Both of the couple's names and the client's are needed to compare");
        }
        var taken = new java.util.LinkedHashSet<>(NameMatch.words(doc.requestedName()));
        taken.removeAll(NameMatch.words(facts.clientName()));
        if (taken.isEmpty()) {
            return new Check("spouse-surname", label, Outcome.UNKNOWN, "The new name " + doc.requestedName() + " adds no new surname");
        }
        for (String name : doc.names()) {
            if (NameMatch.compare(name, facts.clientName()) != NameMatch.Result.SAME && NameMatch.words(name).containsAll(taken)) {
                return new Check("spouse-surname", label, Outcome.PASS, doc.requestedName() + " takes " + String.join(" ", taken).toLowerCase(Locale.ROOT)
                    + " from \"" + name + "\"");
            }
        }
        return new Check("spouse-surname", label, Outcome.FAIL, "No one else on it is named " + String.join(" ", taken) + ". Names on it: "
            + String.join(", ", doc.names()));
    }

    private static Check disputedTransaction(Extraction doc, Facts facts) {
        String label = "Shows the disputed transaction";
        if (facts.disputedAmounts().isEmpty()) {
            return new Check("transaction", label, Outcome.UNKNOWN, "The client's email gives no amount to look for");
        }
        for (Extraction.Line line : doc.transactions()) {
            if (line.amount() == null) continue;
            BigDecimal amount = line.amount().abs();
            if (facts.disputedAmounts().stream().anyMatch(d -> d.compareTo(amount) == 0)) {
                return new Check("transaction", label, Outcome.PASS, (line.date() == null ? "" : DAY.format(line.date()) + " · ")
                    + (blank(line.description()) ? "" : line.description() + " · ") + TransactionInsights.money(amount));
            }
        }
        String wanted = String.join(" or ", facts.disputedAmounts().stream().sorted().map(TransactionInsights::money).toList());
        String period = doc.periodFrom() != null && doc.periodTo() != null
            ? " The statement covers " + DAY.format(doc.periodFrom()) + " to " + DAY.format(doc.periodTo()) + "." : "";
        return doc.transactions().isEmpty()
            ? new Check("transaction", label, Outcome.UNKNOWN, "No transactions could be read on it")
            : new Check("transaction", label, Outcome.FAIL, "No transaction of " + wanted + " among the " + doc.transactions().size()
                + " listed." + period);
    }

    private static String issuedBy(Extraction doc) {
        return blank(doc.issuer()) ? "" : " from " + doc.issuer();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
