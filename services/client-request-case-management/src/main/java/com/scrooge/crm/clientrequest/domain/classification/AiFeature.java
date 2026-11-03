package com.scrooge.crm.clientrequest.domain.classification;

/** What a model call is for, as its metric line names it. */
public enum AiFeature {
    CLASSIFICATION("classification"),
    REPLY_DRAFT("reply-draft"),
    NAME_CHANGE("name-change"),
    CLIENT_MEMORY("client-memory"),
    MEETING_FACTS("meeting-facts"),
    PRIORITY_RULES("priority-rules"),
    /** A direct {@link LanguageModelPort#complete} call, which no feature makes. */
    OTHER("other");

    private final String value;

    AiFeature(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
