package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.CopyObjectResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * The S3 store against an in-memory {@link S3Client} fake that records every request. It proves the
 * store stays inside the importer role's grants: listing only {@code inbound/} and {@code processing/},
 * reading only with checksum mode, moving by a plain copy then delete, and that S3 failures become
 * safe categories without the bucket or key in the message.
 */
class S3BankFileStoreTest {

    private static final String BUCKET = "crm-bank-files-dev";

    private final FakeS3 s3 = new FakeS3();
    private final S3BankFileStore store = new S3BankFileStore(s3, BUCKET);

    @Test
    void listsOnlyTheInboxInNameOrderWithListedSizes() {
        s3.put("inbound/transactions_2026-11-02T0915.csv", "b");
        s3.put("inbound/transactions_2026-11-02T0900.csv", "aaa");
        s3.put("inbound/nested/", "");
        s3.put("processing/" + UUID.randomUUID() + "/old.csv", "x");
        s3.put("produced/transactions_2026-11-02T0900.csv", "");

        List<BankFile> inbox = store.list(10);

        assertThat(inbox).extracting(BankFile::name)
            .containsExactly("transactions_2026-11-02T0900.csv", "transactions_2026-11-02T0915.csv");
        assertThat(inbox.getFirst().sizeBytes()).isEqualTo(3);
        assertThat(inbox.getFirst().objectKey()).isEqualTo("inbound/transactions_2026-11-02T0900.csv");
        assertThat(s3.listedPrefixes).containsOnly("inbound/");
    }

    @Test
    void listingStopsAtTheLimitAndFollowsContinuationTokens() {
        s3.pageSize = 2;
        for (int i = 0; i < 5; i++) {
            s3.put("inbound/f" + i + ".csv", "x");
        }

        assertThat(store.list(3)).extracting(BankFile::name).containsExactly("f0.csv", "f1.csv", "f2.csv");
        assertThat(store.list(10)).hasSize(5);
        assertThat(s3.listRequests).allSatisfy(request -> {
            assertThat(request.bucket()).isEqualTo(BUCKET);
            assertThat(request.maxKeys()).isEqualTo(1000);
        });
    }

    @Test
    void claimCopiesWithTheDefaultDirectiveThenDeletesTheSource() {
        s3.put("inbound/a.csv", "content");
        UUID runId = UUID.randomUUID();

        BankFile claimed = store.claim(store.list(1).getFirst(), runId);

        assertThat(claimed.objectKey()).isEqualTo("processing/" + runId + "/a.csv");
        assertThat(s3.objects).containsOnlyKeys("processing/" + runId + "/a.csv");
        CopyObjectRequest copy = s3.copies.getFirst();
        assertThat(copy.sourceBucket()).isEqualTo(BUCKET);
        assertThat(copy.destinationBucket()).isEqualTo(BUCKET);
        assertThat(copy.sourceKey()).isEqualTo("inbound/a.csv");
        // No REPLACE directive, tags, ACL or attributes: the role is granted none of them.
        assertThat(copy.metadataDirective()).isNull();
        assertThat(copy.taggingDirective()).isNull();
        assertThat(copy.tagging()).isNull();
        assertThat(copy.acl()).isNull();
        assertThat(copy.checksumAlgorithm()).isEqualTo(ChecksumAlgorithm.SHA256);
        assertThat(s3.deletes).extracting(DeleteObjectRequest::key).containsExactly("inbound/a.csv");
    }

    @Test
    void readAsksForTheChecksumAndComparesIt() {
        s3.put("processing/r/a.csv", "content");

        byte[] content = store.read(new BankFile("a.csv", "processing/r/a.csv", 7), 100);

        assertThat(new String(content, StandardCharsets.UTF_8)).isEqualTo("content");
        assertThat(s3.reads).singleElement().satisfies(read -> {
            assertThat(read.checksumMode()).isEqualTo(ChecksumMode.ENABLED);
            assertThat(read.key()).isEqualTo("processing/r/a.csv");
        });
    }

    @Test
    void aStoredChecksumThatDoesNotMatchTheContentIsAMismatch() {
        s3.put("processing/r/a.csv", "content");
        s3.checksums.put("processing/r/a.csv", S3BankFileStore.base64Sha256("other".getBytes(StandardCharsets.UTF_8)));

        assertCategory(() -> store.read(new BankFile("a.csv", "processing/r/a.csv", 7), 100),
            BankFileFailureCategory.CHECKSUM_MISMATCH);
    }

    @Test
    void aMultipartChecksumIsLeftToTheSdk() {
        s3.put("processing/r/a.csv", "content");
        s3.checksums.put("processing/r/a.csv", "AAAA-2");

        assertThat(store.read(new BankFile("a.csv", "processing/r/a.csv", 7), 100)).hasSize(7);
    }

    @Test
    void theSdksOwnChecksumFailureIsAMismatch() {
        s3.failure = SdkClientException.create("Data read has a different checksum than expected. Was 0x1, but expected 0x2");

        assertCategory(() -> store.read(new BankFile("a.csv", "processing/r/a.csv", 7), 100),
            BankFileFailureCategory.CHECKSUM_MISMATCH);
    }

    @Test
    void aFileOverTheLimitIsRefusedBeforeItIsRead() {
        assertCategory(() -> store.read(new BankFile("a.csv", "processing/r/a.csv", 101), 100),
            BankFileFailureCategory.FILE_TOO_LARGE);
        assertThat(s3.reads).isEmpty();

        // A file that grew after it was listed is still refused.
        s3.put("processing/r/b.csv", "x".repeat(101));
        assertCategory(() -> store.read(new BankFile("b.csv", "processing/r/b.csv", 1), 100),
            BankFileFailureCategory.FILE_TOO_LARGE);
    }

    @Test
    void finishWritesTheResultBesideTheFileUnderItsDay() {
        s3.put("processing/r/a.csv", "content");
        BankFile claimed = new BankFile("a.csv", "processing/r/a.csv", 7);

        store.finish(claimed, BankFileStore.Destination.FAILED, LocalDate.of(2026, 11, 2),
            "{\"status\":\"FAILED\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(s3.objects).containsOnlyKeys("failed/2026/11/02/a.csv", "failed/2026/11/02/a.csv.result.json");
        assertThat(s3.puts).singleElement().satisfies(put -> {
            assertThat(put.contentType()).isEqualTo("application/json");
            assertThat(put.checksumAlgorithm()).isEqualTo(ChecksumAlgorithm.SHA256);
        });
    }

    @Test
    void aProcessedFileWithoutAResultIsOnlyMoved() {
        s3.put("processing/r/a.csv", "content");

        store.finish(new BankFile("a.csv", "processing/r/a.csv", 7), BankFileStore.Destination.PROCESSED,
            LocalDate.of(2026, 1, 9), null);

        assertThat(s3.objects).containsOnlyKeys("processed/2026/01/09/a.csv");
        assertThat(s3.puts).isEmpty();
    }

    @Test
    void returningAFileMovesItBackToTheInbox() {
        s3.put("processing/r/a.csv", "content");

        store.returnToInbox(new BankFile("a.csv", "processing/r/a.csv", 7));

        assertThat(s3.objects).containsOnlyKeys("inbound/a.csv");
    }

    @Test
    void recoveryListsProcessingAndReadsTheRunFromTheKey() {
        UUID runId = UUID.randomUUID();
        s3.put("processing/" + runId + "/a.csv", "content");
        s3.put("processing/not-a-run/b.csv", "x");
        s3.put("processing/stray.csv", "x");

        List<ClaimedBankFile> claimed = store.inProcessing();

        assertThat(claimed).extracting(ClaimedBankFile::runId).containsExactly(runId, null, null);
        assertThat(claimed).extracting(file -> file.file().name()).containsExactly("a.csv", "b.csv", "stray.csv");
        assertThat(s3.listedPrefixes).containsOnly("processing/");
        assertThat(s3.reads).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "403, SOURCE_ACCESS_DENIED",
        "401, SOURCE_ACCESS_DENIED",
        "404, SOURCE_NOT_FOUND",
        "408, TIMEOUT",
        "500, SOURCE_UNAVAILABLE",
        "503, SOURCE_UNAVAILABLE"
    })
    void serviceErrorsBecomeSafeCategories(int status, BankFileFailureCategory category) {
        s3.failure = S3Exception.builder().statusCode(status).message("bucket " + BUCKET + " key inbound/a.csv")
            .build();

        BankFileSourceException failure = assertCategory(() -> store.list(10), category);

        assertThat(failure.getMessage()).doesNotContain(BUCKET).doesNotContain("inbound/a.csv");
    }

    @Test
    void aMissingBucketIsNotFound() {
        s3.failure = NoSuchBucketException.builder().statusCode(404)
            .awsErrorDetails(AwsErrorDetails.builder().errorCode("NoSuchBucket").build()).build();

        assertCategory(() -> store.list(10), BankFileFailureCategory.SOURCE_NOT_FOUND);
    }

    @Test
    void timeoutsAreTimeouts() {
        s3.failure = ApiCallTimeoutException.create(Duration.ofSeconds(30).toMillis());
        assertCategory(() -> store.list(10), BankFileFailureCategory.TIMEOUT);

        s3.failure = ApiCallAttemptTimeoutException.create(Duration.ofSeconds(5).toMillis());
        assertCategory(() -> store.list(10), BankFileFailureCategory.TIMEOUT);

        s3.failure = SdkClientException.builder().message("Unable to execute HTTP request")
            .cause(new SocketTimeoutException("Read timed out")).build();
        assertCategory(() -> store.list(10), BankFileFailureCategory.TIMEOUT);
    }

    @Test
    void anUnreachableEndpointIsUnavailable() {
        s3.failure = SdkClientException.builder().message("Unable to execute HTTP request")
            .cause(new UncheckedIOException(new IOException("Connection refused"))).build();

        assertCategory(() -> store.list(10), BankFileFailureCategory.SOURCE_UNAVAILABLE);
    }

    @Test
    void aFailedCopyLeavesTheSourceInPlace() {
        s3.put("inbound/a.csv", "content");
        s3.failOn = "copy";
        s3.failure = S3Exception.builder().statusCode(403).build();

        assertCategory(() -> store.claim(new BankFile("a.csv", "inbound/a.csv", 7), UUID.randomUUID()),
            BankFileFailureCategory.SOURCE_ACCESS_DENIED);
        assertThat(s3.objects).containsOnlyKeys("inbound/a.csv");
        assertThat(s3.deletes).isEmpty();
    }

    @Test
    void aBucketIsRequired() {
        assertThatThrownBy(() -> new S3BankFileStore(s3, " ")).isInstanceOf(IllegalArgumentException.class);
    }

    private static BankFileSourceException assertCategory(Runnable action, BankFileFailureCategory category) {
        try {
            action.run();
        } catch (BankFileSourceException failure) {
            assertThat(failure.category()).isEqualTo(category);
            return failure;
        }
        throw new AssertionError("expected a " + category + " failure");
    }

    /**
     * An in-memory bucket: keys in name order, as S3 lists them. When {@link #failure} is set, every
     * call (or only the one named by {@link #failOn}) throws it.
     */
    private static final class FakeS3 implements S3Client {

        final Map<String, byte[]> objects = new java.util.TreeMap<>();
        final Map<String, String> checksums = new LinkedHashMap<>();
        final List<String> listedPrefixes = new ArrayList<>();
        final List<ListObjectsV2Request> listRequests = new ArrayList<>();
        final List<GetObjectRequest> reads = new ArrayList<>();
        final List<CopyObjectRequest> copies = new ArrayList<>();
        final List<DeleteObjectRequest> deletes = new ArrayList<>();
        final List<PutObjectRequest> puts = new ArrayList<>();
        int pageSize = 1000;
        SdkException failure;
        String failOn;

        void put(String key, String content) {
            objects.put(key, content.getBytes(StandardCharsets.UTF_8));
        }

        private void maybeFail(String call) {
            if (failure != null && (failOn == null || failOn.equals(call))) {
                throw failure;
            }
        }

        @Override
        public ListObjectsV2Response listObjectsV2(ListObjectsV2Request request) {
            maybeFail("list");
            listRequests.add(request);
            listedPrefixes.add(request.prefix());
            List<String> keys = objects.keySet().stream().filter(key -> key.startsWith(request.prefix()))
                .filter(key -> request.continuationToken() == null || key.compareTo(request.continuationToken()) > 0)
                .toList();
            List<String> page = keys.stream().limit(Math.min(pageSize, request.maxKeys())).toList();
            boolean truncated = keys.size() > page.size();
            return ListObjectsV2Response.builder()
                .contents(page.stream().map(key -> S3Object.builder().key(key).size((long) objects.get(key).length)
                    .build()).toList())
                .isTruncated(truncated)
                .nextContinuationToken(truncated ? page.getLast() : null)
                .build();
        }

        @Override
        public ResponseBytes<GetObjectResponse> getObjectAsBytes(GetObjectRequest request) {
            maybeFail("get");
            reads.add(request);
            byte[] content = objects.get(request.key());
            if (content == null) {
                throw S3Exception.builder().statusCode(404).build();
            }
            String checksum = checksums.getOrDefault(request.key(), S3BankFileStore.base64Sha256(content));
            return ResponseBytes.fromByteArray(GetObjectResponse.builder().checksumSHA256(checksum)
                .contentLength((long) content.length).build(), content);
        }

        @Override
        public CopyObjectResponse copyObject(CopyObjectRequest request) {
            maybeFail("copy");
            copies.add(request);
            byte[] content = objects.get(request.sourceKey());
            if (content == null) {
                throw S3Exception.builder().statusCode(404).build();
            }
            objects.put(request.destinationKey(), content);
            return CopyObjectResponse.builder().build();
        }

        @Override
        public DeleteObjectResponse deleteObject(DeleteObjectRequest request) {
            maybeFail("delete");
            deletes.add(request);
            objects.remove(request.key());
            return DeleteObjectResponse.builder().build();
        }

        @Override
        public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
            maybeFail("put");
            puts.add(request);
            try (var stream = body.contentStreamProvider().newStream()) {
                objects.put(request.key(), stream.readAllBytes());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            return PutObjectResponse.builder().build();
        }

        @Override
        public String serviceName() {
            return "s3";
        }

        @Override
        public void close() {
        }
    }
}
