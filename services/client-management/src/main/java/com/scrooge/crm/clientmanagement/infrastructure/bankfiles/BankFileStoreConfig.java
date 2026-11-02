package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.infrastructure.config.TransactionImportSource;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * The bank file store chosen by {@code crm.bank-files.store}: an S3 bucket or a local directory. It is
 * lazy, built the first time a file import starts, so a Client Management task that never imports
 * (the default in a deployed web service) starts without a bucket or directory configured.
 */
@Configuration
@ConditionalOnProperty(name = TransactionImportSource.PROPERTY, havingValue = TransactionImportSource.FILES,
    matchIfMissing = true)
public class BankFileStoreConfig {

    @Bean
    @Lazy
    BankFileStore bankFileStore(BankFileProperties properties) {
        return switch (properties.store()) {
            case S3 -> {
                String bucket = properties.requiredBucket();
                yield new S3BankFileStore(s3Client(properties.region()), bucket);
            }
            case DIRECTORY -> new LocalDirectoryBankFileStore(Path.of(properties.requiredDirectory()));
        };
    }

    /** The same lightweight HTTP client as the onboarding pipeline; the region falls back to the SDK's chain. */
    private static S3Client s3Client(String region) {
        S3ClientBuilder builder = S3Client.builder().httpClient(UrlConnectionHttpClient.create());
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region));
        }
        return builder.build();
    }
}
