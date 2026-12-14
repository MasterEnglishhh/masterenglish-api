package com.masterenglish.api.infrastructure.redis;

import com.masterenglish.api.modules.results.service.AttemptRateLimitStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Redis-backed sliding-window limiter for attempt operations across API instances. */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.security.rate-limit.backend", havingValue = "redis")
public class RedisAttemptRateLimiter implements AttemptRateLimitStore {

    private static final String KEY_PREFIX = "masterenglish:attempt:rate-limits:";
    private static final Duration RECONNECT_COOLDOWN = Duration.ofSeconds(5);

    private final RedisClient client;
    private final String script;
    private final ReentrantLock connectLock = new ReentrantLock();
    private final AtomicReference<Instant> reconnectAfter = new AtomicReference<>(Instant.EPOCH);
    private volatile StatefulRedisConnection<String, String> connection;

    public RedisAttemptRateLimiter(RedisClient client) throws IOException {
        this.client = client;
        this.script =
                new ClassPathResource("redis/attempt-rate-limit.lua")
                        .getContentAsString(StandardCharsets.UTF_8);
    }

    @Override
    public long checkAndRecord(String scope, UUID userId, Instant now, Duration window, int limit) {
        String key = KEY_PREFIX + scope + ":" + userId;
        long waitMs;
        try {
            waitMs =
                    connection()
                            .sync()
                            .eval(
                                    script,
                                    ScriptOutputType.INTEGER,
                                    new String[] {key},
                                    Long.toString(now.toEpochMilli()),
                                    Long.toString(window.toMillis()),
                                    Integer.toString(limit),
                                    UUID.randomUUID().toString());
        } catch (RedisException ex) {
            log.warn(
                    "Attempt rate-limit Redis operation failed for scope {} ({})",
                    scope,
                    ex.getClass().getSimpleName());
            throw new AttemptRateLimitStore.UnavailableException(
                    "Attempt rate-limit Redis backend unavailable", ex);
        }
        if (waitMs <= 0) {
            return 0;
        }
        return (waitMs + 999) / 1000;
    }

    private StatefulRedisConnection<String, String> connection() {
        StatefulRedisConnection<String, String> current = this.connection;
        if (current != null && current.isOpen()) {
            return current;
        }
        if (Instant.now().isBefore(reconnectAfter.get())) {
            throw new RedisConnectionException("Redis reconnect cooldown active");
        }
        if (!connectLock.tryLock()) {
            throw new RedisConnectionException("Redis reconnect already in progress");
        }
        try {
            current = this.connection;
            if (current != null && current.isOpen()) {
                return current;
            }
            if (Instant.now().isBefore(reconnectAfter.get())) {
                throw new RedisConnectionException("Redis reconnect cooldown active");
            }
            current = client.connect();
            this.connection = current;
            reconnectAfter.set(Instant.EPOCH);
            return current;
        } catch (RedisException exception) {
            reconnectAfter.set(Instant.now().plus(RECONNECT_COOLDOWN));
            throw exception;
        } finally {
            connectLock.unlock();
        }
    }

    @PreDestroy
    void closeConnection() {
        StatefulRedisConnection<String, String> current = this.connection;
        if (current != null) {
            this.connection = null;
            current.close();
        }
    }
}
