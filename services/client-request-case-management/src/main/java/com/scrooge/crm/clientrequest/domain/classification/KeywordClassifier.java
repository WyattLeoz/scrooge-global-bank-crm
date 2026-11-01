package com.scrooge.crm.clientrequest.domain.classification;

import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The fallback used when no model is configured or a model's answer cannot be used. Deliberately
 * simple: it counts category words, and its answer is always marked for an agent to confirm.
 */
public final class KeywordClassifier {

    private static final List<Pattern> PERSONAL_DETAILS = patterns(
        "change (of|my) address", "new address", "moved (house|home|to)", "moving (house|home|to)", "relocat\\w*",
        "residential address", "home address", "mailing address", "update my (details|particulars|address|name|phone|number|email|contact)",
        "change my (details|particulars|address|name|phone|number|email|contact)", "change of name", "name change", "deed poll",
        "married", "marriage certificate", "new (phone|mobile|contact) number", "new email", "nric", "passport", "personal details",
        "particulars");

    /** Wording that only a dispute uses. */
    private static final List<Pattern> DISPUTE_SIGNALS = patterns(
        "dispute\\w*", "unauthori[sz]ed", "did not (make|authori[sz]e)", "didn't (make|authori[sz]e)", "don't recogni[sz]e",
        "do not recogni[sz]e", "unrecogni[sz]ed", "fraud\\w*", "charged (me |us |my card )?(twice|two times)", "double[- ]charged?",
        "duplicate (charge|transaction)", "wrong amount", "overcharged", "refund\\w*", "money back", "chargeback", "never received",
        "not received", "suspicious (transaction|charge)", "card (was )?(lost|stolen)");

    private static final List<Pattern> TRANSACTION_DISPUTE = java.util.stream.Stream.concat(DISPUTE_SIGNALS.stream(),
        patterns("transaction").stream()).toList();

    private KeywordClassifier() {
    }

    /**
     * Whether the words are plainly about a dispute: a charge not recognised, charged twice, a refund, a lost card. A bare
     * "transaction" is not enough, since enquiries mention transactions too.
     */
    public static boolean mentionsDispute(String text) {
        return text != null && score(DISPUTE_SIGNALS, text.toLowerCase(Locale.ROOT)) > 0;
    }

    public static Classification classify(String subject, String body) {
        String text = ((subject == null ? "" : subject) + "\n" + (body == null ? "" : body)).toLowerCase(Locale.ROOT);
        int personal = score(PERSONAL_DETAILS, text);
        int dispute = score(TRANSACTION_DISPUTE, text);
        if (personal == 0 && dispute == 0) {
            return new Classification(RequestCategory.GENERAL_ENQUIRY, 0.4, "No personal-details or dispute wording found",
                Classification.KEYWORD_RULES, true);
        }
        RequestCategory category = dispute > personal ? RequestCategory.TRANSACTION_DISPUTE : RequestCategory.PERSONAL_DETAILS_CHANGE;
        int winner = Math.max(personal, dispute);
        int loser = Math.min(personal, dispute);
        double confidence = loser == 0 ? 0.6 : 0.45;
        String reason = "Matched %d %s phrase%s".formatted(winner,
            category == RequestCategory.TRANSACTION_DISPUTE ? "dispute" : "personal-details", winner == 1 ? "" : "s");
        return new Classification(category, confidence, reason, Classification.KEYWORD_RULES, true);
    }

    private static int score(List<Pattern> patterns, String text) {
        int score = 0;
        for (Pattern pattern : patterns) {
            if (pattern.matcher(text).find()) {
                score++;
            }
        }
        return score;
    }

    private static List<Pattern> patterns(String... phrases) {
        return java.util.Arrays.stream(phrases).map(phrase -> Pattern.compile("\\b" + phrase + "\\b")).toList();
    }
}
