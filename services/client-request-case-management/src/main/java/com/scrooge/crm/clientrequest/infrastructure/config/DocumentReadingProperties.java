package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.documents.*}: {@code provider} is {@code reader} (attachments are stored in the documents
 * bucket and read by the document reader Lambda, services/document-reader) or {@code none} (the default: attachments
 * stay in Gmail and are not read). The reader needs the bucket and the two queue URLs.
 */
@ConfigurationProperties("crm.client-request.documents")
public record DocumentReadingProperties(String provider, String region, String bucket, String readsQueueUrl, String readingsQueueUrl) {

    public DocumentReadingProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("reader") && !provider.equals("none")) {
            throw new IllegalStateException("crm.client-request.documents.provider must be reader or none");
        }
        if (provider.equals("reader") && (blank(bucket) || blank(readsQueueUrl) || blank(readingsQueueUrl))) {
            throw new IllegalStateException("The document reader needs crm.client-request.documents.bucket, reads-queue-url and readings-queue-url");
        }
    }

    public boolean usesReader() {
        return provider.equals("reader");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
