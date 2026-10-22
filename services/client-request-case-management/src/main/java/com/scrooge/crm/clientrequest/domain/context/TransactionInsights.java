package com.scrooge.crm.clientrequest.domain.context;

import com.scrooge.crm.clientrequest.domain.context.ClientRecords.Transaction;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rules over a client's transactions: amounts the client wrote about and common dispute patterns. Pure. */
public final class TransactionInsights {

    static final Duration DUPLICATE_WINDOW = Duration.ofMinutes(10);
    static final Duration RETRY_WINDOW = Duration.ofMinutes(30);
    static final Duration LONG_PENDING = Duration.ofDays(5);
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);

    // "S$89.90", "SGD 1,234.50", "$320", "2450.00": a currency marker or two decimals marks an amount.
    private static final Pattern AMOUNT = Pattern.compile(
        "(?i)(?:(?:S\\$|SGD|\\$)\\s?(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.(\\d{1,2}))?)|(?<![\\d.])(\\d{1,3}(?:,\\d{3})+|\\d+)\\.(\\d{2})(?!\\d|\\.\\d)");

    private TransactionInsights() {
    }

    /** Money amounts written in the client's words, at two decimals. */
    public static Set<BigDecimal> amountsMentioned(String text) {
        Set<BigDecimal> amounts = new LinkedHashSet<>();
        if (text == null) {
            return amounts;
        }
        Matcher matcher = AMOUNT.matcher(text);
        while (matcher.find()) {
            String whole = matcher.group(1) != null ? matcher.group(1) : matcher.group(3);
            String cents = matcher.group(1) != null ? matcher.group(2) : matcher.group(4);
            BigDecimal amount = new BigDecimal(whole.replace(",", "") + (cents == null ? "" : "." + cents))
                .setScale(2, RoundingMode.UNNECESSARY);
            if (amount.signum() > 0) {
                amounts.add(amount);
            }
        }
        return amounts;
    }

    public static List<Observation> observe(List<Transaction> transactions, Set<BigDecimal> mentioned, Instant now) {
        List<Transaction> ordered = transactions.stream().sorted(Comparator.comparing(Transaction::occurredAt)).toList();
        List<Observation> observations = new ArrayList<>();
        for (BigDecimal amount : mentioned) {
            List<Transaction> matches = ordered.stream().filter(t -> sameAmount(t, amount)).toList();
            if (!matches.isEmpty()) {
                observations.add(new Observation(Observation.Kind.AMOUNT_MENTIONED,
                    "%s, which the client mentioned, matches %d transaction%s (%s)".formatted(
                        money(amount), matches.size(), matches.size() == 1 ? "" : "s", describeDays(matches)),
                    ids(matches)));
            }
        }
        for (int i = 0; i < ordered.size(); i++) {
            Transaction first = ordered.get(i);
            for (int j = i + 1; j < ordered.size(); j++) {
                Transaction next = ordered.get(j);
                Duration gap = Duration.between(first.occurredAt(), next.occurredAt());
                if (gap.compareTo(RETRY_WINDOW) > 0) {
                    break;
                }
                if (!sameAccountAndAmount(first, next) || !"WITHDRAWAL".equals(first.type()) || !"WITHDRAWAL".equals(next.type())) {
                    continue;
                }
                if ("COMPLETED".equals(first.status()) && "COMPLETED".equals(next.status()) && gap.compareTo(DUPLICATE_WINDOW) <= 0) {
                    observations.add(new Observation(Observation.Kind.POSSIBLE_DUPLICATE,
                        "%s was charged twice, %s apart, on %s".formatted(money(first.amount()), minutes(gap), day(first.occurredAt())),
                        List.of(first.transactionId(), next.transactionId())));
                } else if ("FAILED".equals(first.status()) && "COMPLETED".equals(next.status())) {
                    observations.add(new Observation(Observation.Kind.FAILED_THEN_CHARGED,
                        "A %s payment failed and the same amount completed %s later, on %s".formatted(
                            money(first.amount()), minutes(gap), day(first.occurredAt())),
                        List.of(first.transactionId(), next.transactionId())));
                }
            }
        }
        for (Transaction transaction : ordered) {
            Duration age = Duration.between(transaction.occurredAt(), now);
            if ("PENDING".equals(transaction.status()) && age.compareTo(LONG_PENDING) > 0) {
                observations.add(new Observation(Observation.Kind.LONG_PENDING,
                    "%s has been pending for %d days, since %s".formatted(money(transaction.amount()), age.toDays(), day(transaction.occurredAt())),
                    List.of(transaction.transactionId())));
            }
        }
        return observations;
    }

    public static String money(BigDecimal amount) {
        return "S$" + String.format(Locale.ENGLISH, "%,.2f", amount);
    }

    public static String minute(Instant instant) {
        return MINUTE.format(instant.atZone(SINGAPORE));
    }

    private static String day(Instant instant) {
        return DAY.format(instant.atZone(SINGAPORE));
    }

    private static String describeDays(List<Transaction> matches) {
        List<String> days = matches.stream().map(t -> day(t.occurredAt())).distinct().limit(3).toList();
        return String.join(", ", days) + (matches.size() > 3 ? ", ..." : "");
    }

    private static String minutes(Duration gap) {
        long minutes = Math.max(1, gap.toMinutes());
        return minutes + (minutes == 1 ? " minute" : " minutes");
    }

    private static boolean sameAmount(Transaction transaction, BigDecimal amount) {
        return transaction.amount() != null && transaction.amount().compareTo(amount) == 0;
    }

    private static boolean sameAccountAndAmount(Transaction a, Transaction b) {
        return a.accountId().equals(b.accountId()) && a.amount().compareTo(b.amount()) == 0;
    }

    private static List<java.util.UUID> ids(List<Transaction> transactions) {
        return transactions.stream().map(Transaction::transactionId).toList();
    }
}
