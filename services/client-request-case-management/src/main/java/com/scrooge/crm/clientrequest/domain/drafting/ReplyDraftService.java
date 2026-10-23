package com.scrooge.crm.clientrequest.domain.drafting;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import java.util.ArrayList;
import java.util.List;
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

    public ReplyDraft draft(String caseNumber, String agentId) {
        CaseDetail detail = cases.get(caseNumber, agentId);
        CaseContext context = contexts.contextFor(detail, agentId);
        ReplyFacts facts = ReplyFacts.from(detail, context);
        List<String> warnings = new ArrayList<>();
        if (context.status() != CaseContext.Status.AVAILABLE) {
            warnings.add("Client records were not available, so the draft does not use them.");
        }

        String written = null;
        if (model.isEnabled()) {
            try {
                written = model.complete(ReplyWriter.SYSTEM_PROMPT, ReplyWriter.prompt(facts), MAX_TOKENS, TEMPERATURE);
            } catch (RuntimeException e) {
                // The prompt holds client data, so only the failure type is logged.
                log.warn("Reply draft model call failed for {}: {}", caseNumber, e.getClass().getSimpleName());
            }
            if (written == null || written.isBlank()) {
                warnings.add("The AI draft was unavailable, so this is a standard template.");
            }
        }
        boolean fromModel = written != null && !written.isBlank();
        ReplyWriter.Checked checked = ReplyWriter.check(fromModel ? ReplyWriter.withReminder(written, facts) : ReplyWriter.template(facts));
        warnings.addAll(checked.warnings());
        if (facts.findings().isEmpty() && ReplyWriter.claimsToSee(checked.text())) {
            // The model sometimes restates the client's own claim as something the bank found.
            warnings.add("Says the bank can see a transaction, but nothing in the client's records matched. Check this before "
                + "sending.");
        }
        return new ReplyDraft(checked.text(), fromModel ? "model" : "template", fromModel ? model.modelId() : null,
            facts.summary(), warnings);
    }
}
