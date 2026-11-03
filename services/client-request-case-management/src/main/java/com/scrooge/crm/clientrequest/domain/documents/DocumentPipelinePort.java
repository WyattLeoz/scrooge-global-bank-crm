package com.scrooge.crm.clientrequest.domain.documents;

import java.util.List;

/**
 * Where attachments are kept and how they are read: the documents bucket and the document reader Lambda. Storing a
 * file under a key queues a read; the result comes back later as a message for {@link DocumentReadingService#apply}.
 */
public interface DocumentPipelinePort {

    boolean isEnabled();

    /** Stores a file; the reader is asked to read it. */
    void store(String key, byte[] content, String mimeType);

    /** The stored file, or empty when it is no longer stored (deleted after its retention period). */
    java.util.Optional<byte[]> content(String key);

    boolean exists(String key);

    /** Asks the reader to read a stored file again. */
    void readAgain(String key);

    /**
     * Deletes a stored file for good, every version of it, as when its client is erased. A key that is already gone is
     * not an error, so deleting twice is safe.
     */
    void delete(String key);

    /** Results waiting to be applied; each must be {@link #done} once applied, or it is delivered again. */
    List<Result> results();

    void done(Result result);

    /** @param handle what {@link #done} needs to remove it */
    record Result(String handle, String body) {
    }
}
