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
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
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

    @Test
    @SuppressWarnings("unchecked")
    void deletingAFileDeletesEveryVersionAndDeleteMarkerOfThatKeyOnly() {
        S3Client s3 = mock(S3Client.class);
        String key = "cases/c1/a1";
        when(s3.listObjectVersions(any(Consumer.class))).thenReturn(ListObjectVersionsResponse.builder()
            .versions(ObjectVersion.builder().key(key).versionId("v2").build(), ObjectVersion.builder().key(key).versionId("v1").build(),
                ObjectVersion.builder().key(key + "-other").versionId("v9").build())
            .deleteMarkers(DeleteMarkerEntry.builder().key(key).versionId("m1").build())
            .isTruncated(false).build());
        var adapter = new AwsDocumentPipelineAdapter(
            new DocumentReadingProperties("reader", "ap-southeast-1", "bucket", "reads-url", "readings-url"), s3, mock(SqsClient.class));

        adapter.delete(key);

        ArgumentCaptor<Consumer<ListObjectVersionsRequest.Builder>> listed = ArgumentCaptor.forClass(Consumer.class);
        verify(s3).listObjectVersions(listed.capture());
        ListObjectVersionsRequest.Builder list = ListObjectVersionsRequest.builder();
        listed.getValue().accept(list);
        assertThat(list.build().bucket()).isEqualTo("bucket");
        assertThat(list.build().prefix()).isEqualTo(key);
        ArgumentCaptor<Consumer<DeleteObjectRequest.Builder>> deleted = ArgumentCaptor.forClass(Consumer.class);
        verify(s3, org.mockito.Mockito.times(3)).deleteObject(deleted.capture());
        assertThat(deleted.getAllValues()).map(consumer -> {
            DeleteObjectRequest.Builder delete = DeleteObjectRequest.builder();
            consumer.accept(delete);
            return delete.build().bucket() + ":" + delete.build().key() + "@" + delete.build().versionId();
        }).containsExactly("bucket:" + key + "@v2", "bucket:" + key + "@v1", "bucket:" + key + "@m1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deletingAFileAlreadyGoneDoesNothing() {
        S3Client s3 = mock(S3Client.class);
        when(s3.listObjectVersions(any(Consumer.class))).thenReturn(ListObjectVersionsResponse.builder().isTruncated(false).build());
        var adapter = new AwsDocumentPipelineAdapter(
            new DocumentReadingProperties("reader", "ap-southeast-1", "bucket", "reads-url", "readings-url"), s3, mock(SqsClient.class));

        adapter.delete("cases/c1/a1");

        verify(s3, org.mockito.Mockito.never()).deleteObject(any(Consumer.class));
    }

    @Test
    void withoutTheReaderDeletingIsANoOp() {
        var adapter = new AwsDocumentPipelineAdapter(new DocumentReadingProperties("none", null, null, null, null));

        adapter.delete("cases/c1/a1");

        assertThat(adapter.isEnabled()).isFalse();
    }
}
