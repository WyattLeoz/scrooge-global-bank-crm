package com.scrooge.crm.clientrequest.domain.mailbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns an agent's fetch preferences into a Gmail search query. The query only narrows what is read;
 * whether a message becomes a case is still decided by matching the sender to the agent's clients.
 *
 * <p>Every value is reduced to characters that cannot change the query's meaning, so a preference can
 * never widen a search (an injected {@code OR} or {@code -} is impossible).
 */
public final class GmailQuery {

    /** Above this, the sender filter is left out of the query (Gmail caps query length) and done on the server. */
    public static final int MAX_SENDERS_IN_QUERY = 40;

    static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N} _./&-]{1,100}");
    private static final Pattern EMAIL = Pattern.compile("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9.-]+\\.[a-z]{2,}");
    private static final Pattern KEYWORD_UNSAFE = Pattern.compile("[^\\p{L}\\p{N} '&.@_-]");
    public static final int MAX_KEYWORDS = 10;

    private GmailQuery() {
    }

    public static String build(MailboxPreference preference, Collection<String> clientEmails) {
        List<String> parts = new ArrayList<>();
        String label = preference.label();
        if (label != null && !label.isBlank()) {
            // Gmail writes spaces in label names as hyphens in search.
            parts.add("label:" + label.strip().replace(' ', '-').replace("&", ""));
        } else {
            parts.add("in:inbox");
        }
        parts.add("newer_than:" + preference.lookbackDays() + "d");
        parts.add("-from:me");
        if (preference.skipPromotionsAndSocial()) {
            parts.add("-category:promotions");
            parts.add("-category:social");
        }
        if (preference.attachmentsOnly()) {
            parts.add("has:attachment");
        }
        List<String> keywords = keywords(preference.keywords());
        if (!keywords.isEmpty()) {
            parts.add("{" + String.join(" ", keywords) + "}");
        }
        if (clientEmails != null) {
            List<String> senders = clientEmails.stream()
                .map(email -> email == null ? "" : email.strip().toLowerCase(Locale.ROOT))
                .filter(email -> EMAIL.matcher(email).matches())
                .distinct()
                .sorted()
                .toList();
            if (!senders.isEmpty() && senders.size() <= MAX_SENDERS_IN_QUERY) {
                parts.add("from:(" + String.join(" OR ", senders) + ")");
            }
        }
        return String.join(" ", parts);
    }

    /** Comma-separated terms, each made safe; a term with a space becomes a quoted phrase. */
    public static List<String> keywords(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
            .map(term -> KEYWORD_UNSAFE.matcher(term).replaceAll(" ").strip().replaceAll("\\s+", " ").replaceAll("^-+", "").strip())
            .filter(term -> !term.isEmpty())
            .filter(term -> !term.equalsIgnoreCase("or") && !term.equalsIgnoreCase("and"))
            .map(term -> term.contains(" ") ? "\"" + term + "\"" : term)
            .distinct()
            .limit(MAX_KEYWORDS)
            .toList();
    }

    public static boolean isValidLabel(String label) {
        return label == null || label.isBlank() || LABEL.matcher(label.strip()).matches();
    }
}
