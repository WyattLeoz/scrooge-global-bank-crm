package com.scrooge.crm.meetingcopilot.domain.context;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Invariant 4, in one place: relevance window, duplicate removal, size
 * budget. Pure - no Spring, no I/O, no clock access; every input arrives as
 * a parameter, per {@code AGENTS.md}'s rule for a {@code *Policy} class.
 *
 * <p>Candidates are ranked most-recent-first (ties broken by source kind,
 * then source ref, for determinism), then a single pass applies all three
 * rules in order: window, then dedupe, then budget. The budget check is
 * greedy - it stops at the first candidate that would exceed either cap
 * rather than skipping it to try a smaller one later, so the output is
 * always a prefix of the ranked, deduped list.
 */
public final class ContextSelectionPolicy {

    /**
     * Selects the context to send to the model.
     *
     * @param candidates    everything gathered, unfiltered
     * @param referenceTime the point the relevance window is measured from - the meeting's
     *                      scheduled start, not necessarily "now"
     * @param budget        the window width and size caps to enforce
     * @return the selected items, in the order they were chosen (rank order, budget-capped)
     */
    public List<SelectedContextItem> select(List<ContextCandidate> candidates, Instant referenceTime, ContextBudget budget) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(referenceTime, "referenceTime");
        Objects.requireNonNull(budget, "budget");

        Instant windowStart = referenceTime.minus(budget.lookback());
        Instant windowEnd = referenceTime.plus(budget.lookahead());

        List<ContextCandidate> ranked = candidates.stream()
                .filter(candidate -> !candidate.occurredAt().isBefore(windowStart)
                        && !candidate.occurredAt().isAfter(windowEnd))
                .sorted(Comparator.comparing(ContextCandidate::occurredAt).reversed()
                        .thenComparingInt(candidate -> candidate.sourceKind().ordinal())
                        .thenComparing(ContextCandidate::sourceRef))
                .toList();

        List<SelectedContextItem> selected = new ArrayList<>();
        Set<String> seenHashes = new HashSet<>();
        int charactersUsed = 0;

        for (ContextCandidate candidate : ranked) {
            String hash = contentHash(candidate.content());
            if (!seenHashes.add(hash)) {
                continue;
            }
            int contentLength = candidate.content().length();
            if (selected.size() >= budget.maxItems() || charactersUsed + contentLength > budget.maxCharacters()) {
                break;
            }
            selected.add(new SelectedContextItem(
                    candidate.sourceKind(), candidate.sourceRef(), candidate.occurredAt(),
                    candidate.content(), candidate.title(), candidate.sourceUrl(), hash, selected.size()));
            charactersUsed += contentLength;
        }

        return List.copyOf(selected);
    }

    /**
     * Package-visible so {@code ContextAssemblyService} can tell which of a
     * freshly re-run selection's items correspond to candidates a specific
     * tool call just gathered, without duplicating the normalization rule.
     */
    static String contentHash(String content) {
        String normalized = content.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is a mandatory JDK algorithm (JLS platform requirement); this cannot happen.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
