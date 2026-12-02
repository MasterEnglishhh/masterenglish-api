package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.common.api.SearchPatterns;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.common.events.LearningEvents;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.entity.UserStatus;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitEventRepository;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitRepository;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.RefreshTokenRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.identity.service.AuthenticationService;
import com.masterenglish.api.modules.identity.service.LoginRateLimitSubjects;
import com.masterenglish.api.modules.identity.service.RateLimiterService;
import com.masterenglish.api.modules.identity.service.impl.IdentityCleanupJob;
import com.masterenglish.api.modules.vocabulary.repository.DeckRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordRepository;
import com.masterenglish.api.modules.vocabulary.service.VocabularySeedService;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.address=127.0.0.1",
            "app.security.cookie-secure=false",
            "app.registration.breach-check-enabled=false"
        })
class SecurityHardeningIntegrationTests {

    @LocalServerPort int port;
    @Autowired JsonMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate tx;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired UserRepository userRepository;
    @Autowired AuthSessionRepository authSessionRepository;
    @Autowired RefreshTokenRepository refreshTokenRepository;
    @Autowired AuthRateLimitRepository rateLimitRepository;
    @Autowired AuthRateLimitEventRepository rateLimitEventRepository;
    @Autowired LoginRateLimitSubjects rateLimitSubjects;
    @Autowired RateLimiterService rateLimiterService;
    @Autowired AuthenticationService authenticationService;
    @Autowired IdentityCleanupJob identityCleanupJob;
    @Autowired VocabularySeedService vocabularySeedService;
    @Autowired WordRepository wordRepository;
    @Autowired DeckRepository deckRepository;
    @Autowired LearningEvents learningEvents;

    @Test
    void tieredJsonSizeFilterAndLoginPasswordByteCapWorkEndToEnd() throws Exception {
        var csrf = fetchCsrf();
        String csrfCookie = csrf.cookie();
        String csrfHeader = csrf.header();
        String csrfToken = csrf.token();

        String body20KiB = "{\"email\":\"a@b.com\",\"password\":\"" + "x".repeat(20 * 1024) + "\"}";
        var authOver16KiB =
                send(
                        request("/api/v1/auth/login")
                                .header("Content-Type", "application/json")
                                .header("Cookie", csrfCookie)
                                .header(csrfHeader, csrfToken)
                                .POST(HttpRequest.BodyPublishers.ofString(body20KiB))
                                .build());
        assertThat(authOver16KiB.statusCode()).isEqualTo(413);
        assertThat(json(authOver16KiB).get("code")).isEqualTo("PAYLOAD_TOO_LARGE");

        // Non-auth /api/v1/ allows 20 KiB past the filter (401 unauthenticated), rejects >64 KiB
        // (413).
        var session20KiB =
                send(
                        request("/api/v1/study-sessions")
                                .header("Content-Type", "application/json")
                                .header("Cookie", csrfCookie)
                                .header(csrfHeader, csrfToken)
                                .POST(HttpRequest.BodyPublishers.ofString(body20KiB))
                                .build());
        assertThat(session20KiB.statusCode()).isEqualTo(401);

        String body70KiB = "{\"sourceType\":\"" + "x".repeat(70 * 1024) + "\"}";
        var sessionOver64KiB =
                send(
                        request("/api/v1/study-sessions")
                                .header("Content-Type", "application/json")
                                .header("Cookie", csrfCookie)
                                .header(csrfHeader, csrfToken)
                                .POST(HttpRequest.BodyPublishers.ofString(body70KiB))
                                .build());
        assertThat(sessionOver64KiB.statusCode()).isEqualTo(413);
        assertThat(json(sessionOver64KiB).get("code")).isEqualTo("PAYLOAD_TOO_LARGE");

        // LoginRequest rejects >72 UTF-8 byte passwords with 400 VALIDATION_ERROR.
        String login73Bytes =
                mapper.writeValueAsString(
                        Map.of("email", "short@example.test", "password", "p".repeat(73)));
        var badPassword =
                send(
                        request("/api/v1/auth/login")
                                .header("Content-Type", "application/json")
                                .header("Cookie", csrfCookie)
                                .header(csrfHeader, csrfToken)
                                .POST(HttpRequest.BodyPublishers.ofString(login73Bytes))
                                .build());
        assertThat(badPassword.statusCode()).isEqualTo(400);
        assertThat(json(badPassword).get("code")).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void nativeRemoteIpResolutionTracksForwardedClientIpFromTrustedLoopbackProxy()
            throws Exception {
        var csrf = fetchCsrf();
        String forwardedIp = "198.51.100.77";
        String email = "proxy-check-" + UUID.randomUUID() + "@example.test";
        String loginBody =
                mapper.writeValueAsString(Map.of("email", email, "password", "WrongPassword#123"));
        var res =
                send(
                        request("/api/v1/auth/login")
                                .header("Content-Type", "application/json")
                                .header("Cookie", csrf.cookie())
                                .header(csrf.header(), csrf.token())
                                .header("X-Forwarded-For", forwardedIp)
                                .POST(HttpRequest.BodyPublishers.ofString(loginBody))
                                .build());
        assertThat(res.statusCode()).isEqualTo(401);
        assertThat(
                        rateLimitRepository.findByScopeAndSubjectHash(
                                LoginRateLimitSubjects.IP_SCOPE,
                                rateLimitSubjects.ipHash(forwardedIp)))
                .isPresent();
    }

    @Test
    void expiredTemporaryLockAutoUnlocksOnValidLoginWhileActiveLockStaysBlocked() {
        String email = "temp-lock-" + UUID.randomUUID() + "@example.test";
        String password = "ValidPassword#123";
        UUID userId =
                tx.execute(
                        status -> {
                            Role learner = entityManager.find(Role.class, (short) 1);
                            User user =
                                    new User(email, passwordEncoder.encode(password), "Minh", "Lê");
                            user.addRole(learner);
                            user.markEmailVerified(Instant.now());
                            user.lock(Instant.now().plusSeconds(300));
                            return userRepository.saveAndFlush(user).getId();
                        });

        assertThatThrownBy(
                        () ->
                                authenticationService.authenticate(
                                        email, password, "JUnit", "203.0.113.20"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED));

        // Reset login failure counters so the follow-up test tests lock state cleanly.
        rateLimiterService.resetLoginFailure(email);
        tx.executeWithoutResult(
                status -> {
                    User locked = userRepository.findById(userId).orElseThrow();
                    locked.lock(Instant.now().minusSeconds(30));
                    userRepository.saveAndFlush(locked);
                });

        var result = authenticationService.authenticate(email, password, "JUnit", "203.0.113.20");
        assertThat(result.accessToken()).isNotBlank();

        User unlocked = userRepository.findById(userId).orElseThrow();
        assertThat(unlocked.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(unlocked.getLockedUntil()).isNull();
    }

    @Test
    void concurrentLoginFailuresSerializeAndTriggerBlockWithoutLostCounts() throws Exception {
        String email = "race-" + UUID.randomUUID() + "@example.test";
        String ip = "203.0.113.33";
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            var futures = new java.util.ArrayList<Future<?>>();
            for (int i = 0; i < threads; i++) {
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    start.await();
                                    rateLimiterService.recordLoginFailure(email, ip);
                                    return null;
                                }));
            }
            ready.await();
            start.countDown();
            for (var future : futures) {
                future.get();
            }
        }
        assertThatThrownBy(() -> rateLimiterService.checkLoginRateLimit(email, ip))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void identityCleanupJobDeletesExpiredRecordsAndPreservesRecentOnes() {
        Instant now = Instant.now();
        UUID userId =
                tx.execute(
                        status -> {
                            Role learner = entityManager.find(Role.class, (short) 1);
                            User user =
                                    new User(
                                            "cleanup-" + UUID.randomUUID() + "@example.test",
                                            passwordEncoder.encode("CleanupPass#123"),
                                            "An",
                                            "Trần");
                            user.addRole(learner);
                            user.markEmailVerified(now);
                            return userRepository.saveAndFlush(user).getId();
                        });

        UUID expiredSessionId = UUID.randomUUID();
        UUID freshSessionId = UUID.randomUUID();
        UUID expiredTokenId = UUID.randomUUID();
        UUID expiredLimitId = UUID.randomUUID();
        UUID freshLimitId = UUID.randomUUID();
        UUID expiredRegChallengeId = UUID.randomUUID();
        UUID expiredResetChallengeId = UUID.randomUUID();
        UUID expiredRegId = UUID.randomUUID();
        UUID expiredGrantId = UUID.randomUUID();

        String expiredHash = "0".repeat(64);
        String freshHash = "1".repeat(64);

        tx.executeWithoutResult(
                status -> {
                    jdbc.update(
                            """
                            INSERT INTO auth_sessions (id, user_id, created_at, expires_at)
                            VALUES (?, ?, ?, ?)
                            """,
                            expiredSessionId,
                            userId,
                            Timestamp.from(now.minus(Duration.ofDays(42))),
                            Timestamp.from(now.minus(Duration.ofDays(35))));
                    jdbc.update(
                            """
                            INSERT INTO refresh_tokens (id, session_id, token_hash, issued_at, expires_at)
                            VALUES (?, ?, ?, ?, ?)
                            """,
                            expiredTokenId,
                            expiredSessionId,
                            "a".repeat(64),
                            Timestamp.from(now.minus(Duration.ofDays(42))),
                            Timestamp.from(now.minus(Duration.ofDays(35))));
                    jdbc.update(
                            """
                            INSERT INTO auth_sessions (id, user_id, created_at, expires_at)
                            VALUES (?, ?, ?, ?)
                            """,
                            freshSessionId,
                            userId,
                            Timestamp.from(now.minus(Duration.ofHours(1))),
                            Timestamp.from(now.plus(Duration.ofDays(6))));

                    jdbc.update(
                            """
                            INSERT INTO auth_rate_limits (id, scope, subject_hash, updated_at)
                            VALUES (?, 'LOGIN_FAILURE_EMAIL', ?, ?)
                            """,
                            expiredLimitId,
                            expiredHash,
                            Timestamp.from(now.minus(Duration.ofDays(10))));
                    jdbc.update(
                            """
                            INSERT INTO auth_rate_limit_events (rate_limit_id, occurred_at)
                            VALUES (?, ?)
                            """,
                            expiredLimitId,
                            Timestamp.from(now.minus(Duration.ofDays(3))));

                    jdbc.update(
                            """
                            INSERT INTO auth_rate_limits (id, scope, subject_hash, updated_at)
                            VALUES (?, 'LOGIN_FAILURE_EMAIL', ?, ?)
                            """,
                            freshLimitId,
                            freshHash,
                            Timestamp.from(now));
                    jdbc.update(
                            """
                            INSERT INTO auth_rate_limit_events (rate_limit_id, occurred_at)
                            VALUES (?, ?)
                            """,
                            freshLimitId,
                            Timestamp.from(now.minus(Duration.ofMinutes(5))));

                    Instant challengeCreated = now.minus(Duration.ofDays(40));
                    jdbc.update(
                            """
                            INSERT INTO otp_challenges (id, user_id, purpose, otp_hmac, expires_at, last_sent_at, consumed_at, created_at)
                            VALUES (?, ?, 'EMAIL_VERIFICATION', NULL, ?, ?, ?, ?)
                            """,
                            expiredRegChallengeId,
                            userId,
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(5))),
                            Timestamp.from(challengeCreated),
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(1))),
                            Timestamp.from(challengeCreated));
                    jdbc.update(
                            """
                            INSERT INTO registration_requests (id, user_id, otp_challenge_id, pending_first_name, pending_last_name, pending_password_hash, expires_at, completed_at, created_at, updated_at)
                            VALUES (?, ?, ?, 'An', 'Trần', NULL, ?, ?, ?, ?)
                            """,
                            expiredRegId,
                            userId,
                            expiredRegChallengeId,
                            Timestamp.from(challengeCreated.plus(Duration.ofDays(1))),
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(1))),
                            Timestamp.from(challengeCreated),
                            Timestamp.from(challengeCreated));

                    jdbc.update(
                            """
                            INSERT INTO otp_challenges (id, user_id, purpose, otp_hmac, expires_at, last_sent_at, consumed_at, created_at)
                            VALUES (?, ?, 'PASSWORD_RESET', NULL, ?, ?, ?, ?)
                            """,
                            expiredResetChallengeId,
                            userId,
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(5))),
                            Timestamp.from(challengeCreated),
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(1))),
                            Timestamp.from(challengeCreated));
                    jdbc.update(
                            """
                            INSERT INTO password_reset_grants (id, user_id, otp_challenge_id, grant_hash, auth_version_at_issue, issued_at, expires_at, invalidated_at)
                            VALUES (?, ?, ?, NULL, 0, ?, ?, ?)
                            """,
                            expiredGrantId,
                            userId,
                            expiredResetChallengeId,
                            Timestamp.from(challengeCreated),
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(5))),
                            Timestamp.from(challengeCreated.plus(Duration.ofMinutes(2))));
                });

        var summary = identityCleanupJob.runCleanup();
        assertThat(summary.totalDeleted()).isGreaterThanOrEqualTo(6);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM auth_sessions WHERE id = ?",
                                Integer.class,
                                expiredSessionId))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM refresh_tokens WHERE id = ?",
                                Integer.class,
                                expiredTokenId))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM auth_rate_limits WHERE id = ?",
                                Integer.class,
                                expiredLimitId))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM registration_requests WHERE id = ?",
                                Integer.class,
                                expiredRegId))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM password_reset_grants WHERE id = ?",
                                Integer.class,
                                expiredGrantId))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM otp_challenges WHERE id IN (?, ?)",
                                Integer.class,
                                expiredRegChallengeId,
                                expiredResetChallengeId))
                .isZero();

        // Recent records survive cleanup.
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM auth_sessions WHERE id = ?",
                                Integer.class,
                                freshSessionId))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM auth_rate_limits WHERE id = ?",
                                Integer.class,
                                freshLimitId))
                .isEqualTo(1);
    }

    @Test
    void escapedLikeQueriesDoNotTreatPercentOrUnderscoreAsWildcards() {
        String uniqueEmail = "like-check-" + UUID.randomUUID() + "@example.test";
        UUID adminId =
                tx.execute(
                        status -> {
                            Role contentAdmin =
                                    entityManager
                                            .createQuery(
                                                    "SELECT r FROM Role r WHERE r.code = :code",
                                                    Role.class)
                                            .setParameter(
                                                    "code",
                                                    com.masterenglish.api.common.security.RoleCode
                                                            .CONTENT_ADMIN)
                                            .getSingleResult();
                            User u =
                                    new User(
                                            uniqueEmail,
                                            passwordEncoder.encode("LikeCheck#123"),
                                            "Hoa",
                                            "Phạm");
                            u.addRole(contentAdmin);
                            u.markEmailVerified(Instant.now());
                            return userRepository.saveAndFlush(u).getId();
                        });
        vocabularySeedService.seedVocabularyData(adminId);

        assertThat(
                        wordRepository
                                .searchWords(
                                        SearchPatterns.lowerPrefixPattern("%"),
                                        null,
                                        null,
                                        PageRequest.of(0, 20))
                                .getContent())
                .isEmpty();
        assertThat(
                        deckRepository
                                .searchByTitle(
                                        SearchPatterns.lowerContainsPattern("_"),
                                        PageRequest.of(0, 20))
                                .getContent())
                .isEmpty();
        assertThat(
                        userRepository
                                .findAdminUsers(
                                        SearchPatterns.lowerContainsPattern("%"),
                                        null,
                                        null,
                                        PageRequest.of(0, 20))
                                .getContent())
                .isEmpty();
    }

    @Test
    void studySessionActivityDaysComputeInProfileTimezoneDespiteSpoofedClientTimezones() {
        UUID userId =
                tx.execute(
                        status -> {
                            Role learner = entityManager.find(Role.class, (short) 1);
                            Role contentAdmin =
                                    entityManager
                                            .createQuery(
                                                    "SELECT r FROM Role r WHERE r.code = :code",
                                                    Role.class)
                                            .setParameter(
                                                    "code",
                                                    com.masterenglish.api.common.security.RoleCode
                                                            .CONTENT_ADMIN)
                                            .getSingleResult();
                            User user =
                                    new User(
                                            "streak-" + UUID.randomUUID() + "@example.test",
                                            passwordEncoder.encode("StreakPass#123"),
                                            "Bảo",
                                            "Nguyễn");
                            user.addRole(learner);
                            user.addRole(contentAdmin);
                            user.markEmailVerified(Instant.now());
                            return userRepository.saveAndFlush(user).getId();
                        });
        vocabularySeedService.seedVocabularyData(userId);
        UUID senseId =
                jdbc.queryForObject(
                        "SELECT id FROM word_senses WHERE is_archived = false LIMIT 1", UUID.class);

        // 2026-11-28T10:00:00Z is 2026-11-28 in Asia/Ho_Chi_Minh, 2026-11-29 in Pacific/Kiritimati,
        // and 2026-11-27 in Pacific/Midway. Client-supplied local_day values cannot forge 3 days.
        Instant sameInstant = Instant.parse("2026-11-28T10:00:00Z");
        tx.executeWithoutResult(
                status -> {
                    jdbc.update(
                            """
                            INSERT INTO study_sessions (id, user_id, source_type, word_sense_id, timezone, local_day, credit_token, started_at, last_credited_at, closed_at, active_seconds)
                            VALUES (?, ?, 'FLASHCARD', ?, 'Pacific/Kiritimati', DATE '2026-11-29', ?, ?, ?, ?, 120.000),
                                   (?, ?, 'FLASHCARD', ?, 'Pacific/Midway', DATE '2026-11-27', ?, ?, ?, ?, 120.000)
                            """,
                            UUID.randomUUID(),
                            userId,
                            senseId,
                            UUID.randomUUID(),
                            Timestamp.from(sameInstant),
                            Timestamp.from(sameInstant.plusSeconds(120)),
                            Timestamp.from(sameInstant.plusSeconds(120)),
                            UUID.randomUUID(),
                            userId,
                            senseId,
                            UUID.randomUUID(),
                            Timestamp.from(sameInstant),
                            Timestamp.from(sameInstant.plusSeconds(120)),
                            Timestamp.from(sameInstant.plusSeconds(120)));
                });

        Set<LocalDate> days = learningEvents.findActivityLocalDays(userId, "Asia/Ho_Chi_Minh");
        assertThat(days).containsExactly(LocalDate.of(2026, 11, 28));
    }

    private CsrfBootstrap fetchCsrf() throws Exception {
        var bootstrap = send(request("/api/v1/auth/csrf").GET().build());
        String cookie = bootstrap.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        Map<?, ?> json = json(bootstrap);
        return new CsrfBootstrap(
                cookie, (String) json.get("headerName"), (String) json.get("token"));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        try (HttpClient client =
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private Map<?, ?> json(HttpResponse<String> response) {
        return mapper.readValue(response.body(), Map.class);
    }

    private record CsrfBootstrap(String cookie, String header, String token) {}
}
