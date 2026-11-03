package com.scrooge.crm.clientrequest.domain.drafting;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Suggests a reply from the case, the client's records and their earlier cases. The model writes it
 * when one is configured; otherwise, or if it fails, a template does, so the agent always gets a
 * starting point. Either way the draft is checked, and only ever put in front of the agent.
 */
@Service
public class ReplyDraftService {

    static final int MAX_TOKENS = 700;
    static final double TEMPERATURE = 0.3;
    private static final Logger log = LoggerFactory.getLogger(ReplyDraftService.class);

    private final CaseService cases;
    private final CaseContextService contexts;
    private final LanguageModelPort model;

    public ReplyDraftService(CaseService cases, CaseContextService contexts, LanguageModelPort model) {
        this.cases = cases;
        this.contexts = contexts;
        this.model = model;
    }

    /**
     * A usable draft, or null when the call failed or the draft was blank or claimed an outcome. A claim is kept in
     * {@code claimed}, so the caller can ask for a rewrite without it.
     */
    private String complete(String caseNumber, String system, String prompt, String[] claimed) {
        try {
            return model.ask(AiFeature.REPLY_DRAFT, system, prompt, MAX_TOKENS, TEMPERATURE, text -> {
                if (text == null || text.isBlank()) {
                    return Optional.<String>empty();
                }
                claimed[0] = ReplyWriter.claimedOutcome(text);
                return claimed[0] == null ? Optional.of(text) : Optional.<String>empty();
            }).orElse(null);
        } catch (RuntimeException e) {
            // The prompt holds client data, so only the failure type is logged.
            log.warn("Reply draft model call failed for {}: {}", caseNumber, e.getClass().getSimpleName());
            return null;
        }
    }

    public ReplyDraft draft(String caseNumber, String agentId) {
        CaseDetail detail = cases.get(caseNumber, agentId);
        CaseContext context = contexts.contextFor(detail, agentId);
        ReplyFacts facts = ReplyFacts.from(detail, context);
        List<String> warnings = new ArrayList<>();
        // With Client Management down, the model restated the client's own claim as something the bank had
        // seen ("we can see two charges"). This is rare, so the standard reply goes out instead.
        boolean recordsDown = context.status() == CaseContext.Status.UNAVAILABLE;
        if (recordsDown) {
            warnings.add("Client records could not be loaded, so this is a standard reply. Try Draft reply again shortly "
                + "for one based on the client's records.");
        } else if (context.status() != CaseContext.Status.AVAILABLE) {
            warnings.add("Client records were not available, so the draft does not use them.");
        }

        String written = null;
        String fallback = recordsDown ? "records-unavailable" : model.isEnabled() ? null : "model-off";
        if (model.isEnabled() && !recordsDown) {
            String prompt = ReplyWriter.prompt(facts);
            String system = ReplyWriter.systemPrompt(facts);
            String[] claimed = {null};
            written = complete(caseNumber, system, prompt, claimed);
            String claim = claimed[0];
            if (claim != null) {
                // Text in the email (a fake "attached document", say) can talk the model into saying a change was
                // made. A rule in the prompt was not enough, so the draft is checked: one rewrite, then the template.
                claimed[0] = null;
                written = complete(caseNumber, system, prompt + ReplyWriter.withoutClaim(claim), claimed);
                if (claimed[0] != null) {
                    written = null;
                    fallback = "claimed-outcome";
                    warnings.add("The AI draft said a change was made or an outcome was settled, so this is a standard reply.");
                }
            }
            if ((written == null || written.isBlank()) && claim == null) {
                warnings.add("The AI draft was unavailable, so this is a standard template.");
                fallback = "model-failed";
            } else if (written == null || written.isBlank()) {
                fallback = fallback == null ? "model-failed" : fallback;
            }
        }
        boolean fromModel = written != null && !written.isBlank();
        ReplyWriter.Checked checked = ReplyWriter.check(fromModel
            ? ReplyWriter.withReminder(ReplyWriter.withCallOpening(written, facts), facts) : ReplyWriter.template(facts));
        warnings.addAll(checked.warnings());
        if (facts.findings().isEmpty() && ReplyWriter.claimsToSee(checked.text())) {
            // The model sometimes restates the client's own claim as something the bank found.
            warnings.add("Says the bank can see a transaction, but nothing in the client's records matched. Check this before "
                + "sending.");
        }
        ReplyDraft draft = new ReplyDraft(checked.text(), fromModel ? "model" : "template", fromModel ? model.modelId() : null,
            facts.summary(), warnings, fromModel ? null : fallback);
        // Recorded so the lake can show how often Draft reply is used and how much agents change it.
        cases.recordDraft(caseNumber, agentId, draft.generatedBy(), draft.model(), draft.fallback(), draft.warnings().size(), draft.text());
        return draft;
    }
}
