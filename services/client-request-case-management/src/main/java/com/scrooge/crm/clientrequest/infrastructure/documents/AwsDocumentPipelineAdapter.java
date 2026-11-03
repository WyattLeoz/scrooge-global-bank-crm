package com.scrooge.crm.clientrequest.infrastructure.documents;

import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * The documents bucket and the document reader's queues. Files are encrypted with the bucket's KMS key; credentials
 * come from the default AWS chain (the task role when deployed). With any provider other than {@code reader} it is
 * present but disabled and never builds a client.
 */
@Component
class AwsDocumentPipelineAdapter implements DocumentPipelinePort {

    /** Long enough to apply a batch of results; a result not done by then is delivered again. */
    static final int VISIBILITY_SECONDS = 120;
    /** SQS's longest wait: an empty queue costs one request every 20 s per task, and a result still arrives at once. */
    static final int WAIT_SECONDS = 20;

    private final DocumentReadingProperties properties;
    private final S3Client s3;
    private final SqsClient sqs;
    private final JsonMapper json = JsonMapper.builder().build();

    @org.springframework.beans.factory.annotation.Autowired
    AwsDocumentPipelineAdapter(DocumentReadingProperties properties) {
        this.properties = properties;
        if (!properties.usesReader()) {
            this.s3 = null;
            this.sqs = null;
            return;
        }
        S3ClientBuilder s3Builder = S3Client.builder().httpClient(UrlConnectionHttpClient.create());
        SqsClientBuilder sqsBuilder = SqsClient.builder().httpClient(UrlConnectionHttpClient.create());
        if (properties.region() != null && !properties.region().isBlank()) {
            s3Builder.region(Region.of(properties.region().strip()));
            sqsBuilder.region(Region.of(properties.region().strip()));
        }
        this.s3 = s3Builder.build();
        this.sqs = sqsBuilder.build();
    }

    /** With clients made elsewhere, for tests. */
    AwsDocumentPipelineAdapter(DocumentReadingProperties properties, S3Client s3, SqsClient sqs) {
        this.properties = properties;
        this.s3 = s3;
        this.sqs = sqs;
    }

    @Override
    public boolean isEnabled() {
        return s3 != null;
    }

    /** Encrypted by the bucket's default key; naming SSE-KMS here without a key would use S3's own aws/s3 key instead. */
    @Override
    public void store(String key, byte[] content, String mimeType) {
        s3.putObject(request -> request.bucket(properties.bucket()).key(key).contentType(mimeType), RequestBody.fromBytes(content));
    }

    @Override
    public Optional<byte[]> content(String key) {
        try {
            return Optional.of(s3.getObjectAsBytes(request -> request.bucket(properties.bucket()).key(key)).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    @Override
    public boolean exists(String key) {
        try {
            s3.headObject(request -> request.bucket(properties.bucket()).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) return false;
            throw e;
        }
    }

    @Override
    public void readAgain(String key) {
        String body = json.writeValueAsString(java.util.Map.of("bucket", properties.bucket(), "key", key));
        sqs.sendMessage(request -> request.queueUrl(properties.readsQueueUrl()).messageBody(body));
    }

    /**
     * The bucket is versioned, so a plain delete would only add a delete marker and leave the file until the lifecycle
     * rule expires noncurrent versions. Each version and marker of the key is deleted instead (task role:
     * s3:ListBucketVersions on the bucket, s3:DeleteObject and s3:DeleteObjectVersion on {@code cases/*}). A key with no
     * versions left lists nothing, so a second delete does nothing.
     */
    @Override
    public void delete(String key) {
        if (s3 == null) {
            return;
        }
        String keyMarker = null;
        String versionMarker = null;
        ListObjectVersionsResponse page;
        do {
            String fromKey = keyMarker;
            String fromVersion = versionMarker;
            page = s3.listObjectVersions(request -> request.bucket(properties.bucket()).prefix(key)
                .keyMarker(fromKey).versionIdMarker(fromVersion));
            java.util.stream.Stream.concat(
                    page.versions().stream().filter(version -> key.equals(version.key())).map(version -> version.versionId()),
                    page.deleteMarkers().stream().filter(marker -> key.equals(marker.key())).map(marker -> marker.versionId()))
                .forEach(versionId -> s3.deleteObject(request -> request.bucket(properties.bucket()).key(key).versionId(versionId)));
            keyMarker = page.nextKeyMarker();
            versionMarker = page.nextVersionIdMarker();
        } while (Boolean.TRUE.equals(page.isTruncated()));
    }

    @Override
    public List<Result> results() {
        // Long polling: waits up to 20 s for a result, so one arrives at once and empty polls are rare.
        return sqs.receiveMessage(request -> request.queueUrl(properties.readingsQueueUrl()).maxNumberOfMessages(10)
                .waitTimeSeconds(WAIT_SECONDS).visibilityTimeout(VISIBILITY_SECONDS))
            .messages().stream().map(message -> new Result(message.receiptHandle(), message.body())).toList();
    }

    @Override
    public void done(Result result) {
        sqs.deleteMessage(request -> request.queueUrl(properties.readingsQueueUrl()).receiptHandle(result.handle()));
    }

    @PreDestroy
    void close() {
        if (s3 != null) {
            s3.close();
            sqs.close();
        }
    }
}
