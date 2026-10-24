package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import com.scrooge.crm.clientrequest.domain.documents.ReaderResult;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReadingsPollerTest {

    private final DocumentPipelinePort pipeline = mock(DocumentPipelinePort.class);
    private final DocumentReadingService documents = mock(DocumentReadingService.class);
    private final ReadingsPoller poller = new ReadingsPoller(pipeline, documents);

    private static DocumentPipelinePort.Result result(String body) {
        return new DocumentPipelinePort.Result("handle-" + body.hashCode(), body);
    }

    @Test
    void anAppliedResultIsRemovedFromTheQueue() {
        var read = result("{\"key\": \"cases/c/a\", \"status\": \"FAILED\", \"detail\": \"x\"}");
        when(pipeline.results()).thenReturn(List.of(read));
        poller.poll();
        verify(documents).apply(new ReaderResult("cases/c/a", ReadingStatus.FAILED, null, "x", null));
        verify(pipeline).done(read);
    }

    @Test
    void aResultThatCannotBeParsedOrAppliedStaysOnTheQueueForRetryOrTheDeadLetterQueue() {
        var garbled = result("not json");
        var failing = result("{\"key\": \"cases/c/b\", \"status\": \"FAILED\"}");
        var fine = result("{\"key\": \"cases/c/c\", \"status\": \"FAILED\"}");
        when(pipeline.results()).thenReturn(List.of(garbled, failing, fine));
        doThrow(new IllegalStateException("database down")).when(documents)
            .apply(new ReaderResult("cases/c/b", ReadingStatus.FAILED, null, null, null));

        poller.poll();

        verify(pipeline, never()).done(garbled);
        verify(pipeline, never()).done(failing);
        verify(pipeline).done(fine);  // one bad result does not hold up the rest
    }

    @Test
    void waitingReadingsAreExpiredEvenWhenTheQueueCannotBeRead() {
        when(pipeline.results()).thenThrow(new IllegalStateException("queue unavailable"));
        poller.poll();
        poller.expireStale();
        verify(documents).expireStale();
        verify(documents, never()).apply(any());
    }
}
