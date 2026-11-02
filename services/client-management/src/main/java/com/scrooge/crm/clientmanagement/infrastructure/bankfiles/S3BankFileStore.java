package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * The bank file store as an S3 bucket, shaped to the importer's least-privilege role:
 *
 * <ul>
 *   <li>it lists only with the {@code inbound/} or {@code processing/} prefix, and recovery finds
 *       claimed files by listing {@code processing/}, never by probing a key (a missing key answers
 *       403 to a role without list access to it);</li>
 *   <li>it reads with {@code GetObject} only from those two prefixes, sizes come from the listing, and
 *       a read asks S3 for the stored SHA-256 ({@code ChecksumMode.ENABLED}), which the SDK verifies;
 *       the importer also compares it with its own digest when it is a whole-object checksum;</li>
 *   <li>a move is a {@code CopyObject} with the default metadata directive, followed by a
 *       {@code DeleteObject} of the source, which is only ever in {@code inbound/} or
 *       {@code processing/}; copies ask for a SHA-256 so the copy is checked too.</li>
 * </ul>
 *
 * <p>
 * A copy then delete is not atomic. It is safe because callers move files only while holding the
 * import lock, and recovery reconciles {@code processing/} with the import runs. S3 errors become a
 * {@link BankFileSourceException} with a safe category; no key, bucket name or credential is put in
 * a message.
 */
public class S3BankFileStore implements BankFileStore, AutoCloseable {

    static final String INBOUND = "inbound/";
    static final String PROCESSING = "processing/";
    static final String PROCESSED = "processed/";
    static final String FAILED = "failed/";
    static final String RESULT_SUFFIX = ".result.json";

    private static final int LIST_PAGE = 1000;

    private final S3Client s3;
    private final String bucket;

    public S3BankFileStore(S3Client s3, String bucket) {
        if (s3 == null || bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("S3 client and bucket are required");
        }
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public List<BankFile> list(int max) {
        List<BankFile> files = new ArrayList<>();
        for (S3Object object : listAll(INBOUND, max, "list the bank file inbox")) {
            String name = object.key().substring(INBOUND.length());
            if (!name.isEmpty() && !name.endsWith("/")) {
                files.add(new BankFile(name, object.key(), sizeOf(object)));
            }
        }
        return files;
    }

    @Override
    public BankFile claim(BankFile inbound, UUID runId) {
        String key = PROCESSING + runId + "/" + inbound.name();
        move(inbound.objectKey(), key, "claim a bank file");
        return new BankFile(inbound.name(), key, inbound.sizeBytes());
    }

    @Override
    public byte[] read(BankFile file, long maxBytes) {
        if (file.sizeBytes() > maxBytes) {
            throw tooLarge();
        }
        ResponseBytes<GetObjectResponse> object = call("read a bank file", () -> s3.getObjectAsBytes(builder ->
            builder.bucket(bucket).key(file.objectKey()).checksumMode(ChecksumMode.ENABLED)));
        byte[] content = object.asByteArray();
        if (content.length > maxBytes) {
            throw tooLarge();
        }
        String stored = object.response().checksumSHA256();
        // A multipart upload's checksum is a checksum of part checksums ("...-<parts>"); only a
        // whole-object checksum can be compared with the content's own digest.
        if (stored != null && !stored.contains("-") && !stored.equals(base64Sha256(content))) {
            throw new BankFileSourceException(BankFileFailureCategory.CHECKSUM_MISMATCH,
                "The bank file content does not match its stored SHA-256");
        }
        return content;
    }

    @Override
    public void finish(BankFile claimed, Destination destination, LocalDate day, byte[] result) {
        String folder = (destination == Destination.PROCESSED ? PROCESSED : FAILED)
            + String.format(Locale.ROOT, "%04d/%02d/%02d/", day.getYear(), day.getMonthValue(), day.getDayOfMonth());
        if (result != null) {
            call("write a bank file result", () -> s3.putObject(builder -> builder.bucket(bucket)
                    .key(folder + claimed.name() + RESULT_SUFFIX).contentType("application/json")
                    .checksumAlgorithm(ChecksumAlgorithm.SHA256),
                RequestBody.fromBytes(result)));
        }
        move(claimed.objectKey(), folder + claimed.name(), "file away a bank file");
    }

    @Override
    public void returnToInbox(BankFile claimed) {
        move(claimed.objectKey(), INBOUND + claimed.name(), "return a bank file to the inbox");
    }

    @Override
    public List<ClaimedBankFile> inProcessing() {
        List<ClaimedBankFile> claimed = new ArrayList<>();
        for (S3Object object : listAll(PROCESSING, Integer.MAX_VALUE, "list claimed bank files")) {
            String rest = object.key().substring(PROCESSING.length());
            int slash = rest.indexOf('/');
            String name = slash < 0 ? rest : rest.substring(slash + 1);
            if (name.isEmpty() || name.endsWith("/")) {
                continue;
            }
            claimed.add(new ClaimedBankFile(slash < 0 ? null : runId(rest.substring(0, slash)),
                new BankFile(name, object.key(), sizeOf(object))));
        }
        return claimed;
    }

    @Override
    public void close() {
        s3.close();
    }

    private List<S3Object> listAll(String prefix, int max, String action) {
        List<S3Object> objects = new ArrayList<>();
        String token = null;
        do {
            String continuation = token;
            ListObjectsV2Response page = call(action, () -> s3.listObjectsV2(ListObjectsV2Request.builder()
                .bucket(bucket).prefix(prefix).maxKeys(LIST_PAGE).continuationToken(continuation).build()));
            for (S3Object object : page.contents()) {
                if (objects.size() >= max) {
                    return objects;
                }
                objects.add(object);
            }
            token = Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
        } while (token != null && objects.size() < max);
        return objects;
    }

    private void move(String from, String to, String action) {
        call(action, () -> s3.copyObject(builder -> builder.sourceBucket(bucket).sourceKey(from)
            .destinationBucket(bucket).destinationKey(to).checksumAlgorithm(ChecksumAlgorithm.SHA256)));
        call(action, () -> s3.deleteObject(builder -> builder.bucket(bucket).key(from)));
    }

    private static <T> T call(String action, Supplier<T> request) {
        try {
            return request.get();
        } catch (SdkException failure) {
            throw classify(failure, action);
        }
    }

    /**
     * The safe category of an S3 failure. 401 and 403 are access denied, which also covers a KMS key
     * the role may not use and a key that does not exist; 404 is a missing bucket or key; timeouts are
     * timeouts; a checksum the SDK found wrong is a checksum mismatch; anything else is unavailable.
     */
    static BankFileSourceException classify(SdkException failure, String action) {
        String message = "Could not " + action;
        if (failure instanceof S3Exception service) {
            int status = service.statusCode();
            if (status == 401 || status == 403) {
                return new BankFileSourceException(BankFileFailureCategory.SOURCE_ACCESS_DENIED,
                    message + ": access denied", failure);
            }
            if (status == 404) {
                return new BankFileSourceException(BankFileFailureCategory.SOURCE_NOT_FOUND,
                    message + ": the bucket or file does not exist", failure);
            }
            if (status == 408) {
                return new BankFileSourceException(BankFileFailureCategory.TIMEOUT, message + ": timed out", failure);
            }
            return new BankFileSourceException(BankFileFailureCategory.SOURCE_UNAVAILABLE,
                message + ": the file store is unavailable", failure);
        }
        if (failure instanceof ApiCallTimeoutException || failure instanceof ApiCallAttemptTimeoutException
            || causedByTimeout(failure)) {
            return new BankFileSourceException(BankFileFailureCategory.TIMEOUT, message + ": timed out", failure);
        }
        if (failure instanceof SdkClientException && failure.getMessage() != null
            && failure.getMessage().toLowerCase(Locale.ROOT).contains("checksum")) {
            return new BankFileSourceException(BankFileFailureCategory.CHECKSUM_MISMATCH,
                message + ": the content does not match its stored checksum", failure);
        }
        return new BankFileSourceException(BankFileFailureCategory.SOURCE_UNAVAILABLE,
            message + ": the file store could not be reached", failure);
    }

    private static boolean causedByTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof java.net.http.HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static BankFileSourceException tooLarge() {
        return new BankFileSourceException(BankFileFailureCategory.FILE_TOO_LARGE,
            "The bank file is over the size limit");
    }

    private static long sizeOf(S3Object object) {
        return object.size() == null ? 0 : object.size();
    }

    private static UUID runId(String segment) {
        try {
            return UUID.fromString(segment);
        } catch (IllegalArgumentException notARun) {
            return null;
        }
    }

    static String base64Sha256(byte[] content) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is not available", missing);
        }
    }
}
