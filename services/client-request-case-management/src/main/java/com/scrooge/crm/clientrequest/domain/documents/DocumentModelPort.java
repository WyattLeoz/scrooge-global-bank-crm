package com.scrooge.crm.clientrequest.domain.documents;

/**
 * A model that reads a file (a PDF or an image) together with a text instruction and answers with text.
 * Only reading: {@link DocumentExtractor} checks the answer and {@link DocumentChecks} decides.
 */
public interface DocumentModelPort {

    boolean isEnabled();

    String modelId();

    /**
     * @param mimeType one of {@link DocumentExtractor#SUPPORTED}
     * @throws RuntimeException on any provider failure
     */
    String read(String systemPrompt, String instruction, byte[] file, String mimeType);
}
