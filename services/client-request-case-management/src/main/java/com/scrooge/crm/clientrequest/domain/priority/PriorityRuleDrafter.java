package com.scrooge.crm.clientrequest.domain.priority;

import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/**
 * Turns an agent's own words ("stolen cards first, then anyone waiting over a day") into priority rules for
 * them to check. The model only writes rules in the fixed format; it never ranks a case, and nothing is
 * saved until the agent saves the rules. An answer that is not valid rules is sent back once with the
 * problem, then refused.
 */
@Service
public class PriorityRuleDrafter {

    private static final Logger log = LoggerFactory.getLogger(PriorityRuleDrafter.class);
    static final int MAX_INSTRUCTION = 1000;
    private static final TypeReference<List<PriorityRule>> RULES = new TypeReference<>() {
    };

    static final String SYSTEM_PROMPT = """
        You turn a bank relationship manager's description of how they want their client request cases ordered \
        into priority rules. Rules are checked in order and a case takes the number of the first rule it matches, \
        so put the most urgent first. Cases that match no rule come last.

        Each rule is {"name": "...", "when": {...}}. Every condition in "when" must hold. Use only these \
        conditions, and leave out any a rule does not need:
        - "categories": any of ["PERSONAL_DETAILS_CHANGE", "TRANSACTION_DISPUTE", "GENERAL_ENQUIRY"]
        - "statuses": any of ["NEW", "IN_REVIEW", "NEEDS_INFORMATION", "ESCALATED", "APPROVED"]
        - "words": words or phrases, any of which the client's email mentions (at most 20)
        - "clientWaitingHours": the client's latest email has had no reply for at least this many hours
        - "openForDays": the case was opened at least this many days ago
        - "noChangeForDays": nothing on the case has changed for at least this many days
        - "amountAtLeast": the email mentions an amount of at least this many dollars (a number)
        - "categoryUnconfirmed": true when the automatic category still needs confirming
        - "flagged": true when the manager flagged the case
        - "dueWithinHours": the case is due within this many hours or already overdue; 0 means overdue only. \
        Disputes are due 3 working days after opening, personal details changes 5, general enquiries 2
        Every rule needs at least one condition. Do not add a rule for everything else: cases that match no rule \
        already come last.
        At most 20 rules. Names are plain English, up to 80 characters, saying what the rule catches.
        If something they ask for cannot be written with these conditions, leave it out and say so in "notes".

        Answer with one JSON object and nothing else:
        {"rules": [...], "notes": "one or two short sentences on anything you could not do, or an empty string"}""";

    private final LanguageModelPort model;

    public PriorityRuleDrafter(LanguageModelPort model) {
        this.model = model;
    }

    /** @param notes what the model says it could not do; empty when nothing */
    public record Draft(List<PriorityRule> rules, String notes) {
    }

    public Draft draft(String instruction, List<PriorityRule> current) {
        if (!model.isEnabled()) {
            throw new CaseValidationException("instruction", "Drafting rules with AI is off here. Add rules by hand.");
        }
        String asked = instruction == null ? "" : instruction.strip();
        if (asked.isEmpty() || asked.length() > MAX_INSTRUCTION) {
            throw new CaseValidationException("instruction", "Describe how to order your cases in up to " + MAX_INSTRUCTION + " characters.");
        }
        String message = "Their current rules, which they may be asking you to change:\n"
            + PriorityService.JSON.writeValueAsString(current) + "\n\n<request>\n" + asked + "\n</request>";
        String problem = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            String prompt = problem == null ? message
                : message + "\n\nYour last answer could not be used: " + problem + " Answer again with valid rules.";
            String[] unusable = {null};
            Optional<Draft> drafted;
            try {
                drafted = model.ask(AiFeature.PRIORITY_RULES, SYSTEM_PROMPT, prompt, 2000, 0.0, answer -> {
                    try {
                        return Optional.of(parse(answer));
                    } catch (CaseValidationException e) {
                        unusable[0] = e.getMessage();
                    } catch (RuntimeException e) {
                        unusable[0] = "it was not one JSON object with a \"rules\" list in the format given.";
                    }
                    return Optional.empty();
                });
            } catch (RuntimeException e) {
                log.warn("drafting rules with {} failed: {}", model.modelId(), e.getClass().getSimpleName());
                // There is no non-AI draft, so this is 503 rather than rules nobody checked.
                throw new DependencyUnavailableException("The AI did not answer. Try again shortly, or add rules by hand.", e);
            }
            if (drafted.isPresent()) {
                return drafted.get();
            }
            problem = unusable[0];
            log.warn("rules drafted by {} were unusable (attempt {})", model.modelId(), attempt);
        }
        throw new CaseValidationException("instruction", "The AI's rules could not be used (" + problem + ") Try rewording, or add rules by hand.");
    }

    static Draft parse(String answer) {
        int start = answer == null ? -1 : answer.indexOf('{');
        int end = answer == null ? -1 : answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("no JSON object");
        }
        JsonNode node = PriorityService.JSON.readTree(answer.substring(start, end + 1));
        JsonNode rules = node.get("rules");
        if (rules == null || !rules.isArray() || rules.isEmpty()) {
            throw new IllegalArgumentException("no rules");
        }
        List<PriorityRule> parsed = PriorityService.JSON.readValue(rules.toString(), RULES);
        JsonNode notes = node.get("notes");
        String said = notes != null && notes.isString() ? notes.asString().strip() : "";
        // Models like to end with a rule for "everything else". It would match every case, and cases that match no
        // rule already come last, so it is left out rather than failing the whole draft.
        List<PriorityRule> kept = parsed.stream().filter(PriorityRuleDrafter::hasCondition).toList();
        if (kept.isEmpty()) {
            throw new CaseValidationException("rules", "Every rule needs at least one condition.");
        }
        if (kept.size() == parsed.size()) {
            return new Draft(PriorityRules.validate(parsed), said);
        }
        String left = parsed.stream().filter(rule -> !hasCondition(rule))
            .map(rule -> rule == null || rule.name() == null || rule.name().isBlank()
                ? "a rule with no conditions" : "\"" + rule.name().strip() + "\"")
            .collect(Collectors.joining(", "));
        String note = "Left out " + left + ": cases that match no rule already come last.";
        return new Draft(PriorityRules.validate(kept), said.isEmpty() ? note : said + " " + note);
    }

    private static boolean hasCondition(PriorityRule rule) {
        if (rule == null || rule.when() == null) {
            return false;
        }
        PriorityRule.Conditions c = rule.when();
        return c.categories() != null || c.statuses() != null || c.words() != null || c.clientWaitingHours() != null
            || c.openForDays() != null || c.noChangeForDays() != null || c.amountAtLeast() != null
            || c.categoryUnconfirmed() != null || c.flagged() != null || c.dueWithinHours() != null;
    }
}
