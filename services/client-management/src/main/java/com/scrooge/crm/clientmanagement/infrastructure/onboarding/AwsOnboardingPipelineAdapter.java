package com.scrooge.crm.clientmanagement.infrastructure.onboarding;

import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingQueueMessage;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingQueuePort;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingStoragePort;
import com.scrooge.crm.clientmanagement.infrastructure.config.OnboardingProperties;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@EnableConfigurationProperties(OnboardingProperties.class)
public class AwsOnboardingPipelineAdapter implements OnboardingStoragePort, OnboardingQueuePort {

    private static final Logger log = LoggerFactory.getLogger(AwsOnboardingPipelineAdapter.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final OnboardingProperties properties;
    private final S3Client s3;
    private final SqsClient sqs;
    private final S3Presigner presigner;

    private final Map<String, byte[]> dummyStorage = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<OnboardingQueueMessage> dummyQueue = new ConcurrentLinkedQueue<>();

    public AwsOnboardingPipelineAdapter(OnboardingProperties properties) {
        this.properties = properties;
        if (!properties.isAwsConfigured()) {
            this.s3 = null;
            this.sqs = null;
            this.presigner = null;
            return;
        }

        S3Client localS3 = null;
        SqsClient localSqs = null;
        S3Presigner localPresigner = null;

        try {
            S3ClientBuilder s3Builder = S3Client.builder().httpClient(UrlConnectionHttpClient.create());
            SqsClientBuilder sqsBuilder = SqsClient.builder().httpClient(UrlConnectionHttpClient.create());
            S3Presigner.Builder presignerBuilder = S3Presigner.builder();

            if (properties.region() != null && !properties.region().isBlank()) {
                Region region = Region.of(properties.region());
                s3Builder.region(region);
                sqsBuilder.region(region);
                presignerBuilder.region(region);
            }

            if (properties.endpointUrl() != null && !properties.endpointUrl().isBlank()) {
                URI endpoint = URI.create(properties.endpointUrl());
                var creds = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
                s3Builder.endpointOverride(endpoint).credentialsProvider(creds);
                sqsBuilder.endpointOverride(endpoint).credentialsProvider(creds);
                presignerBuilder.endpointOverride(endpoint).credentialsProvider(creds);
            }

            localS3 = s3Builder.build();
            localSqs = sqsBuilder.build();
            localPresigner = presignerBuilder.build();
        } catch (Exception e) {
            log.warn("AWS onboarding clients could not be initialized, falling back to dummy mode: {}", e.getMessage());
            localS3 = null;
            localSqs = null;
            localPresigner = null;
        }

        this.s3 = localS3;
        this.sqs = localSqs;
        this.presigner = localPresigner;
    }

    @Override
    public void store(String key, byte[] content, String mimeType) {
        dummyStorage.put(key, content);
        if (s3 != null) {
            try {
                PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(key)
                    .contentType(mimeType)
                    .build();
                s3.putObject(request, RequestBody.fromBytes(content));
            } catch (Exception e) {
                log.warn("Failed to store object in S3, saved in dummy storage: {}", e.getMessage());
            }
        }
    }

    @Override
    public Optional<byte[]> fetch(String key) {
        if (s3 != null) {
            try {
                byte[] bytes = s3.getObjectAsBytes(r -> r.bucket(properties.bucket()).key(key)).asByteArray();
                return Optional.of(bytes);
            } catch (NoSuchKeyException e) {
                return Optional.empty();
            } catch (Exception e) {
                log.warn("Failed to fetch object from S3, checking dummy storage: {}", e.getMessage());
            }
        }
        return Optional.ofNullable(dummyStorage.get(key));
    }

    @Override
    public String presignedGetUrl(String key, Duration ttl) {
        if (presigner != null) {
            try {
                GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(key)
                    .build();
                GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(ttl)
                    .getObjectRequest(getObjectRequest)
                    .build();
                return presigner.presignGetObject(presignRequest).url().toString();
            } catch (Exception e) {
                log.warn("Failed to generate presigned S3 URL, using fallback: {}", e.getMessage());
            }
        }
        return "https://" + properties.bucket() + ".s3." + properties.region() + ".amazonaws.com/" + key + "?token=dummy";
    }

    @Override
    public void deleteAll(String prefix) {
        if (prefix == null || prefix.isBlank() || !prefix.endsWith("/")) {
            throw new IllegalArgumentException("a folder prefix ending in / is required");
        }
        dummyStorage.keySet().removeIf(key -> key.startsWith(prefix));
        if (s3 == null) {
            return;
        }
        String keyMarker = null;
        String versionMarker = null;
        do {
            String key = keyMarker;
            String version = versionMarker;
            ListObjectVersionsResponse page = s3.listObjectVersions(r -> r.bucket(properties.bucket())
                .prefix(prefix).keyMarker(key).versionIdMarker(version));
            List<ObjectIdentifier> objects = new ArrayList<>();
            page.versions().forEach(v -> objects.add(ObjectIdentifier.builder().key(v.key()).versionId(v.versionId()).build()));
            page.deleteMarkers().forEach(m -> objects.add(ObjectIdentifier.builder().key(m.key()).versionId(m.versionId()).build()));
            if (!objects.isEmpty()) {
                DeleteObjectsResponse deleted = s3.deleteObjects(r -> r.bucket(properties.bucket())
                    .delete(Delete.builder().objects(objects).quiet(true).build()));
                if (deleted.hasErrors() && !deleted.errors().isEmpty()) {
                    throw new IllegalStateException("S3 refused to delete " + deleted.errors().size() + " object versions");
                }
            }
            keyMarker = Boolean.TRUE.equals(page.isTruncated()) ? page.nextKeyMarker() : null;
            versionMarker = Boolean.TRUE.equals(page.isTruncated()) ? page.nextVersionIdMarker() : null;
        } while (keyMarker != null);
    }

    @Override
    public void requestRead(String bucket, String key) {
        if (sqs != null && properties.readsQueueUrl() != null && !properties.readsQueueUrl().isBlank()) {
            try {
                Map<String, String> payload = new java.util.HashMap<>();
                payload.put("bucket", bucket);
                payload.put("key", key);
                if (properties.readingsQueueUrl() != null && !properties.readingsQueueUrl().isBlank()) {
                    payload.put("readingsQueueUrl", properties.readingsQueueUrl());
                }
                String body = OBJECT_MAPPER.writeValueAsString(payload);
                SendMessageRequest request = SendMessageRequest.builder()
                    .queueUrl(properties.readsQueueUrl())
                    .messageBody(body)
                    .build();
                sqs.sendMessage(request);
                return;
            } catch (Exception e) {
                log.warn("Failed to send read request to SQS: {}", e.getMessage());
            }
        }
        log.debug("Read request for bucket={} key={} recorded in dummy mode", bucket, key);
    }

    @Override
    public List<OnboardingQueueMessage> pollReadings() {
        if (sqs != null && properties.readingsQueueUrl() != null && !properties.readingsQueueUrl().isBlank()) {
            try {
                ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                    .queueUrl(properties.readingsQueueUrl())
                    .maxNumberOfMessages(10)
                    .waitTimeSeconds(5)
                    .visibilityTimeout(120)
                    .build();
                ReceiveMessageResponse response = sqs.receiveMessage(request);
                List<OnboardingQueueMessage> messages = new ArrayList<>();
                for (Message msg : response.messages()) {
                    try {
                        JsonNode node = OBJECT_MAPPER.readTree(msg.body());
                        messages.add(parseReading(msg.receiptHandle(), node));
                    } catch (Exception parseEx) {
                        log.warn("Failed to parse SQS message body: {}", parseEx.getMessage());
                    }
                }
                return messages;
            } catch (Exception e) {
                log.warn("Failed to poll readings from SQS: {}", e.getMessage());
            }
        }
        if (!dummyQueue.isEmpty()) {
            List<OnboardingQueueMessage> list = new ArrayList<>();
            OnboardingQueueMessage msg;
            while ((msg = dummyQueue.poll()) != null) {
                list.add(msg);
            }
            return list;
        }
        return Collections.emptyList();
    }

    /**
     * A reading as the document reader sends it. The NRIC/FIN arrives as top-level {@code identityNumber}
     * and {@code identityNumberStatus}, outside {@code extraction}; an older reading with its fields at
     * the top level has them removed before it is kept as the extraction.
     */
    static OnboardingQueueMessage parseReading(String receiptHandle, JsonNode node) {
        String s3Key = node.path("key").asText(null);
        String status = node.path("status").asText("READ");
        String extractionJson = null;
        if (node.has("extraction")) {
            extractionJson = node.path("extraction").toString();
        } else if (node.has("kind") && node instanceof ObjectNode object) {
            ObjectNode fields = object.deepCopy();
            fields.remove("identityNumber");
            fields.remove("identityNumberStatus");
            extractionJson = fields.toString();
        }
        JsonNode number = node.path("identityNumber");
        String identityNumber = number.isString() ? number.asString() : null;
        String identityNumberStatus = node.path("identityNumberStatus").asText(null);
        return new OnboardingQueueMessage(receiptHandle, s3Key, status, extractionJson, identityNumber, identityNumberStatus);
    }

    @Override
    public void acknowledge(String receiptHandle) {
        if (sqs != null && properties.readingsQueueUrl() != null && !properties.readingsQueueUrl().isBlank() && receiptHandle != null) {
            try {
                DeleteMessageRequest request = DeleteMessageRequest.builder()
                    .queueUrl(properties.readingsQueueUrl())
                    .receiptHandle(receiptHandle)
                    .build();
                sqs.deleteMessage(request);
            } catch (Exception e) {
                log.warn("Failed to acknowledge message in SQS: {}", e.getMessage());
            }
        }
    }

    public void enqueueDummyReading(OnboardingQueueMessage message) {
        dummyQueue.add(message);
    }

    @PreDestroy
    public void close() {
        if (s3 != null) {
            try {
                s3.close();
            } catch (Exception ignored) {
            }
        }
        if (sqs != null) {
            try {
                sqs.close();
            } catch (Exception ignored) {
            }
        }
        if (presigner != null) {
            try {
                presigner.close();
            } catch (Exception ignored) {
            }
        }
    }
}
