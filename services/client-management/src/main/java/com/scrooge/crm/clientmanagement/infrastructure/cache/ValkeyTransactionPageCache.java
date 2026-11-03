package com.scrooge.crm.clientmanagement.infrastructure.cache;

import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageKey;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageResult;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SetArgs;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cache-aside for transaction history pages in Valkey.
 *
 * <p>
 * Keys are {@code crm:client-management:transactions:<generation>:<sha-256 of the page key>}, kept for
 * {@code ttl}. {@link #invalidateAll()} increments the generation, so every older page is never read
 * again and expires on its own. Any Valkey failure (refused, timed out, unreadable value) is logged by
 * its type only, and the cache is skipped for {@code retryAfter}: the page then comes from Aurora, as
 * if nothing were cached.
 */
final class ValkeyTransactionPageCache implements TransactionPageCache, AutoCloseable {

    static final String PREFIX = "crm:client-management:transactions:";
    static final String GENERATION = PREFIX + "generation";
    private static final Logger log = LoggerFactory.getLogger(ValkeyTransactionPageCache.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RedisClient client;
    private final ValkeyProperties properties;
    private final Clock clock;
    private volatile StatefulRedisConnection<String, String> connection;
    private volatile Instant skipUntil = Instant.MIN;

    ValkeyTransactionPageCache(ValkeyProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        RedisURI uri = RedisURI.builder()
            .withHost(properties.host())
            .withPort(properties.port())
            .withSsl(properties.tls())
            .withTimeout(properties.timeout())
            .build();
        this.client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder()
            .socketOptions(SocketOptions.builder().connectTimeout(properties.timeout()).build())
            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
            .build());
    }

    @Override
    public Optional<TransactionPageResult> get(TransactionPageKey key) {
        return call("read", commands -> {
            String value = commands.get(pageKey(commands, key));
            return value == null ? null : JSON.readValue(value, CachedPage.class).toResult();
        });
    }

    @Override
    public void put(TransactionPageKey key, TransactionPageResult page) {
        call("write", commands -> commands.set(pageKey(commands, key), JSON.writeValueAsString(CachedPage.of(page)),
            SetArgs.Builder.ex(properties.ttl())));
    }

    @Override
    public void invalidateAll() {
        // Not skipped after a recent failure: a missed invalidation would leave stale pages until they expire.
        try {
            commands().incr(GENERATION);
        } catch (RuntimeException failure) {
            unavailable("invalidate", failure);
        }
    }

    private String pageKey(RedisCommands<String, String> commands, TransactionPageKey key) {
        String generation = commands.get(GENERATION);
        return PREFIX + (generation == null ? "0" : generation) + ":" + sha256(key.canonical());
    }

    private <T> Optional<T> call(String operation, Function<RedisCommands<String, String>, T> work) {
        if (clock.instant().isBefore(skipUntil)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(work.apply(commands()));
        } catch (RuntimeException failure) {
            unavailable(operation, failure);
            return Optional.empty();
        }
    }

    private void unavailable(String operation, RuntimeException failure) {
        skipUntil = clock.instant().plus(properties.retryAfter());
        log.warn("Transaction page cache {} failed ({}); reading Aurora for the next {}", operation,
            failure.getClass().getSimpleName(), properties.retryAfter());
    }

    private RedisCommands<String, String> commands() {
        StatefulRedisConnection<String, String> current = connection;
        if (current == null) {
            synchronized (this) {
                current = connection;
                if (current == null) {
                    current = client.connect();
                    connection = current;
                }
            }
        }
        return current.sync();
    }

    @Override
    public void close() {
        StatefulRedisConnection<String, String> current = connection;
        if (current != null) {
            current.close();
        }
        client.shutdown();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    record CachedPage(List<CachedTransaction> items, int page, int size, long totalElements, int totalPages,
                      boolean hasNext, boolean hasPrevious) {

        static CachedPage of(TransactionPageResult result) {
            return new CachedPage(result.items().stream().map(CachedTransaction::of).toList(), result.page(),
                result.size(), result.totalElements(), result.totalPages(), result.hasNext(), result.hasPrevious());
        }

        TransactionPageResult toResult() {
            return new TransactionPageResult(items.stream().map(CachedTransaction::toTransaction).toList(), page,
                size, totalElements, totalPages, hasNext, hasPrevious);
        }
    }

    record CachedTransaction(UUID transactionId, String sourceSystem, String bankTransactionId, UUID clientId,
                             UUID accountId, String legalEntityId, TransactionType type, BigDecimal amount,
                             String currency, Instant occurredAt, TransactionStatus status, Instant sourceUpdatedAt,
                             Instant importedAt) {

        static CachedTransaction of(BankTransaction transaction) {
            return new CachedTransaction(transaction.transactionId(), transaction.sourceSystem(),
                transaction.bankTransactionId(), transaction.clientId(), transaction.accountId(),
                transaction.legalEntityId(), transaction.type(), transaction.amount(), transaction.currency(),
                transaction.occurredAt(), transaction.status(), transaction.sourceUpdatedAt(), transaction.importedAt());
        }

        BankTransaction toTransaction() {
            return BankTransaction.restore(transactionId, sourceSystem, bankTransactionId, clientId, accountId,
                legalEntityId, type, amount, currency, occurredAt, status, sourceUpdatedAt, importedAt);
        }
    }
}
