package com.scrooge.crm.clientrequest.domain.documents;

/** Reads the text of one document image or single-page PDF. Implemented with Amazon Textract. */
public interface TextReaderPort {

    /** False when no reader is configured; attachments are then left unread. */
    boolean isEnabled();

    /**
     * @return the document's text, one line per line found
     * @throws DocumentUnreadableException if the file cannot be read as a document (format, size, pages)
     */
    String readText(byte[] document);
}
