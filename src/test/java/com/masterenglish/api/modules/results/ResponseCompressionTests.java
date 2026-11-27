package com.masterenglish.api.modules.results;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "app.security.cookie-secure=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ResponseCompressionTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final String PASSWORD = "Password123!@#";

    @LocalServerPort int port;
    @Autowired private Flyway flyway;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private String email;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        email = "gzip-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        User user = new User(email, passwordEncoder.encode(PASSWORD), "Gzip", "Learner");
        user.addRole(learnerRole);
        user.markEmailVerified(Instant.now());
        userRepository.saveAndFlush(user);
    }

    @Test
    void largeAttemptIsGzipped() throws Exception {
        try (HttpClient client =
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build()) {
            Map<String, String> cookies = new LinkedHashMap<>();

            JsonNode csrf1 = fetchCsrf(client, cookies);
            HttpResponse<String> login =
                    client.send(
                            HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                                    .header("Content-Type", "application/json")
                                    .header("Cookie", cookieHeader(cookies))
                                    .header(
                                            csrf1.path("headerName").asText(),
                                            csrf1.path("token").asText())
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    mapper.writeValueAsString(
                                                            Map.of(
                                                                    "email",
                                                                    email,
                                                                    "password",
                                                                    PASSWORD))))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
            collectCookies(login, cookies);

            JsonNode csrf2 = fetchCsrf(client, cookies);
            HttpResponse<byte[]> startResp =
                    client.send(
                            HttpRequest.newBuilder(uri("/api/v1/attempts"))
                                    .header("Content-Type", "application/json")
                                    .header("Accept-Encoding", "gzip")
                                    .header("Cookie", cookieHeader(cookies))
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .header(
                                            csrf2.path("headerName").asText(),
                                            csrf2.path("token").asText())
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                            + S01
                                                            + "\"}}"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofByteArray());
            assertThat(startResp.statusCode()).as(() -> bodyAsText(startResp)).isEqualTo(201);
            assertThat(startResp.headers().firstValue("Content-Encoding")).contains("gzip");

            String decompressedStart = gunzip(startResp.body());
            JsonNode attemptNode = mapper.readTree(decompressedStart);
            assertThat(attemptNode.path("questions").size()).isEqualTo(24);
            String attemptId = attemptNode.path("id").asText();

            HttpResponse<byte[]> getResp =
                    client.send(
                            HttpRequest.newBuilder(uri("/api/v1/attempts/" + attemptId))
                                    .header("Accept-Encoding", "gzip")
                                    .header("Cookie", cookieHeader(cookies))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofByteArray());
            assertThat(getResp.statusCode()).as(() -> bodyAsText(getResp)).isEqualTo(200);
            assertThat(getResp.headers().firstValue("Content-Encoding")).contains("gzip");
            JsonNode fetched = mapper.readTree(gunzip(getResp.body()));
            assertThat(fetched.path("id").asText()).isEqualTo(attemptId);
            assertThat(fetched.path("questions").size()).isEqualTo(24);
        }
    }

    private JsonNode fetchCsrf(HttpClient client, Map<String, String> cookies) throws Exception {
        cookies.remove("XSRF-TOKEN");
        HttpResponse<String> resp =
                client.send(
                        HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        collectCookies(resp, cookies);
        return mapper.readTree(resp.body());
    }

    private static void collectCookies(HttpResponse<?> resp, Map<String, String> cookies) {
        for (String header : resp.headers().allValues("Set-Cookie")) {
            String nameValue = header.split(";", 2)[0].trim();
            int eq = nameValue.indexOf('=');
            if (eq > 0) {
                cookies.put(nameValue.substring(0, eq), nameValue.substring(eq + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("; "));
    }

    private static String bodyAsText(HttpResponse<byte[]> resp) {
        try {
            if (resp.headers().firstValue("Content-Encoding").orElse("").contains("gzip")) {
                return gunzip(resp.body());
            }
            return new String(resp.body(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return new String(resp.body(), StandardCharsets.UTF_8);
        }
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static String gunzip(byte[] compressed) throws Exception {
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return new String(gis.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
