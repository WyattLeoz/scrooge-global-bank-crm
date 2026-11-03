package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Asks the model to read one meeting and keeps only what {@link MeetingFactChecks} lets through. An answer that is not the
 * expected JSON is asked for once more; after that nothing is kept. The transcript, the prompt and the answer are never
 * logged: only the type of a failure is.
 */
@Service
public class MeetingFactExtractor {

    static final double TEMPERATURE = 0.0;
    private static final Logger log = LoggerFactory.getLogger(MeetingFactExtractor.class);

    private final LanguageModelPort model;

    public MeetingFactExtractor(LanguageModelPort model) {
        this.model = model;
    }

    /** False with the keyword provider: reading a meeting needs the model, and no meeting is read without it. */
    public boolean isEnabled() {
        return model.isEnabled();
    }

    public String modelId() {
        return model.modelId();
    }

    /**
     * @return the checked facts, or empty when two answers in a row were not usable
     * @throws MeetingSourceException.Unavailable if the model could not be reached on either try
     */
    public Optional<MeetingFacts> extract(RequestCategory category, List<RequirementCode> pending, List<Sentence> sentences,
                                          MeetingFactChecks.Speakers speakers) {
        String prompt = MeetingFactChecks.prompt(category, pending, sentences, speakers);
        boolean answered = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<MeetingFacts> facts;
            try {
                facts = model.ask(AiFeature.MEETING_FACTS, MeetingFactChecks.SYSTEM_PROMPT, prompt, MeetingFactChecks.MAX_TOKENS,
                    TEMPERATURE, answer -> MeetingFactChecks.check(answer, sentences, speakers));
            } catch (RuntimeException e) {
                log.warn("Meeting reading with {} failed: {}", model.modelId(), e.getClass().getSimpleName());
                continue;
            }
            answered = true;
            if (facts.isPresent()) {
                return facts;
            }
            log.info("Meeting reading with {} gave an unusable answer (try {})", model.modelId(), attempt + 1);
        }
        if (!answered) {
            throw new MeetingSourceException.Unavailable("The AI model could not be reached. Try again shortly.", null);
        }
        return Optional.empty();
    }
}