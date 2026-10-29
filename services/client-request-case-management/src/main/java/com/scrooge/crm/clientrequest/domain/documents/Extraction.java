package com.scrooge.crm.clientrequest.domain.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * What the model read off one document, and from the client's email the change they ask for. Values only:
 * every decision about them is made by {@link DocumentChecks}. No identity number is ever extracted.
 *
 * @param names           people named on the document, the holder or addressee first
 * @param requestedAddress the new address the client's email asks for, if any
 * @param requestedName   the new name the client's email asks for, if any
 * @param foundAt         where on the document each value was read ("page 1, top right"), by field name
 * @param warnings        why the reading should not be taken at face value; empty for a reading from before they were kept
 */
public record Extraction(
    DocumentKind kind,
    List<String> names,
    String address,
    LocalDate issueDate,
    LocalDate expiryDate,
    String issuer,
    LocalDate periodFrom,
    LocalDate periodTo,
    List<Line> transactions,
    String requestedAddress,
    String requestedName,
    Map<String, String> foundAt,
    List<ReadingWarning> warnings
) {

    public Extraction {
        names = names == null ? List.of() : List.copyOf(names);
        transactions = transactions == null ? List.of() : List.copyOf(transactions);
        foundAt = foundAt == null ? Map.of() : Map.copyOf(foundAt);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /** A reading with no warnings. */
    public Extraction(DocumentKind kind, List<String> names, String address, LocalDate issueDate, LocalDate expiryDate, String issuer,
                      LocalDate periodFrom, LocalDate periodTo, List<Line> transactions, String requestedAddress, String requestedName,
                      Map<String, String> foundAt) {
        this(kind, names, address, issueDate, expiryDate, issuer, periodFrom, periodTo, transactions, requestedAddress, requestedName,
            foundAt, List.of());
    }

    /** One transaction listed on a statement. */
    public record Line(LocalDate date, String description, BigDecimal amount) {
    }

    String where(String field) {
        String place = foundAt.get(field);
        return place == null || place.isBlank() ? "" : " (" + place + ")";
    }
}
