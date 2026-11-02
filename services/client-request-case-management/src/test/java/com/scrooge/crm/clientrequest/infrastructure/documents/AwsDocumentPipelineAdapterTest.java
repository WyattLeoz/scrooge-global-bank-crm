package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

class AwsDocumentPipelineAdapterTest {

    @Test
    @SuppressWarnings("unchecked")
    void readingsAreFetchedWithSqsLongestLongPoll() {
        SqsClient sqs = mock(SqsClient.class);
        when(sqs.receiveMessage(any(Consumer.class))).thenReturn(ReceiveMessageResponse.builder().build());
        var adapter = new AwsDocumentPipelineAdapter(
            new DocumentReadingProperties("reader", "ap-southeast-1", "bucket", "reads-url", "readings-url"), mock(S3Client.class), sqs);

        adapter.results();

        ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> request = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).receiveMessage(request.capture());
        ReceiveMessageRequest.Builder built = ReceiveMessageRequest.builder();
        request.getValue().accept(built);
        assertThat(built.build().waitTimeSeconds()).isEqualTo(20);
        assertThat(built.build().queueUrl()).isEqualTo("readings-url");
    }
}
