package com.masterenglish.api.modules.content.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MediaFacadeTests {

    static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    static final UUID SEED_AUDIO = UUID.fromString("e5000000-0002-4000-8000-000000000002");
    static final String SEED_BUCKET = "masterenglish-local-seed";
    static final String SEED_AUDIO_KEY = "content/e5000000-0002-4000-8000-000000000002.mp3";

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ContentEvents contentEvents;

    @BeforeEach
    void seed() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @Test
    void describeMediaReturnsContentOnly() {
        UUID avatarId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                        + " mime_type, file_size_bytes, width, height, checksum_sha256, uploaded_by, status)"
                        + " VALUES (?, 'IMAGE', 'AVATAR', ?, ?, 'avatar.jpg', 'image/jpeg', 12345, 256, 256,"
                        + " '00000000000000000000000000000000000000000000000000000000000000aa', ?, 'READY')",
                avatarId,
                SEED_BUCKET,
                "avatars/" + avatarId + ".jpg",
                SEED_USER);

        try {
            Map<UUID, ContentEvents.MediaDescriptor> result =
                    contentEvents.describeMedia(Set.of(SEED_AUDIO, avatarId, UUID.randomUUID()));

            assertThat(result).containsOnlyKeys(SEED_AUDIO);
            ContentEvents.MediaDescriptor audio = result.get(SEED_AUDIO);
            assertThat(audio.mediaType()).isEqualTo("AUDIO");
            assertThat(audio.mimeType()).isEqualTo("audio/mpeg");
            assertThat(audio.fileSizeBytes()).isEqualTo(160000L);
            assertThat(audio.durationMs()).isEqualTo(19000);
            assertThat(audio.status()).isEqualTo("READY");
        } finally {
            jdbc.update("DELETE FROM media_assets WHERE id = ?", avatarId);
        }
    }

    @Test
    void playbackEmptyWhenStorageMissing() {
        assertThat(contentEvents.mediaPlaybackLocation(SEED_AUDIO)).isEmpty();
    }

    @Nested
    @Import(TestcontainersConfiguration.class)
    @SpringBootTest
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    class WithConfiguredStorage {

        @Autowired private Flyway nestedFlyway;
        @Autowired private JdbcTemplate nestedJdbc;
        @Autowired private ContentEvents nestedContentEvents;
        @MockitoBean private PronunciationStorage storage;

        @BeforeEach
        void seedNested() {
            LocalM05SeedRunner.seedFlyway(nestedFlyway).migrate();
        }

        @Test
        void playbackSignsWhenBucketMatches() {
            URI expected =
                    URI.create("https://r2.example.test/signed/seed-2.mp3?X-Amz-Expires=300");
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            when(storage.signGet(SEED_AUDIO_KEY)).thenReturn(expected);

            Optional<URI> actual = nestedContentEvents.mediaPlaybackLocation(SEED_AUDIO);
            assertThat(actual).contains(expected);

            // Bucket mismatch -> empty
            when(storage.bucket()).thenReturn("other-bucket");
            assertThat(nestedContentEvents.mediaPlaybackLocation(SEED_AUDIO)).isEmpty();

            // ARCHIVED content media still playable when bucket matches
            UUID archivedId = UUID.randomUUID();
            String archivedKey = "content/" + archivedId + ".mp3";
            URI archivedUri = URI.create("https://r2.example.test/signed/archived.mp3");
            nestedJdbc.update(
                    "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                            + " mime_type, file_size_bytes, duration_ms, checksum_sha256, uploaded_by, status, archived_at)"
                            + " VALUES (?, 'AUDIO', 'CONTENT', ?, ?, 'old.mp3', 'audio/mpeg', 10000, 5000,"
                            + " '00000000000000000000000000000000000000000000000000000000000000bb', ?, 'ARCHIVED', CURRENT_TIMESTAMP)",
                    archivedId,
                    SEED_BUCKET,
                    archivedKey,
                    SEED_USER);
            try {
                when(storage.bucket()).thenReturn(SEED_BUCKET);
                when(storage.signGet(archivedKey)).thenReturn(archivedUri);
                assertThat(nestedContentEvents.mediaPlaybackLocation(archivedId))
                        .contains(archivedUri);
            } finally {
                nestedJdbc.update("DELETE FROM media_assets WHERE id = ?", archivedId);
            }
        }

        @Test
        void playbackRejectsNonContentAndUnreadyMedia() {
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            UUID avatarId = UUID.randomUUID();
            UUID pendingId = UUID.randomUUID();
            UUID failedId = UUID.randomUUID();
            nestedJdbc.update(
                    "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                            + " mime_type, file_size_bytes, width, height, checksum_sha256, uploaded_by, status)"
                            + " VALUES (?, 'IMAGE', 'AVATAR', ?, ?, 'avatar.jpg', 'image/jpeg', 12345, 256, 256,"
                            + " '00000000000000000000000000000000000000000000000000000000000000cc', ?, 'READY')",
                    avatarId,
                    SEED_BUCKET,
                    "avatars/" + avatarId + ".jpg",
                    SEED_USER);
            nestedJdbc.update(
                    "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                            + " uploaded_by, status) VALUES (?, 'AUDIO', 'CONTENT', ?, ?, 'pending.mp3', ?, 'PENDING')",
                    pendingId,
                    SEED_BUCKET,
                    "content/" + pendingId + ".mp3",
                    SEED_USER);
            nestedJdbc.update(
                    "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                            + " uploaded_by, status, failure_code) VALUES (?, 'AUDIO', 'CONTENT', ?, ?, 'failed.mp3',"
                            + " ?, 'FAILED', 'TRANSCODE_ERROR')",
                    failedId,
                    SEED_BUCKET,
                    "content/" + failedId + ".mp3",
                    SEED_USER);
            try {
                assertThat(nestedContentEvents.mediaPlaybackLocation(avatarId)).isEmpty();
                assertThat(nestedContentEvents.mediaPlaybackLocation(pendingId)).isEmpty();
                assertThat(nestedContentEvents.mediaPlaybackLocation(failedId)).isEmpty();
                verify(storage, never()).signGet(anyString());
            } finally {
                nestedJdbc.update(
                        "DELETE FROM media_assets WHERE id IN (?, ?, ?)",
                        avatarId,
                        pendingId,
                        failedId);
            }
        }

        @Test
        void playbackRejectsRevokedContentWithoutSigning() {
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            UUID revokedMediaId = UUID.randomUUID();
            String revokedKey = "content/" + revokedMediaId + ".mp3";
            UUID itemId = UUID.randomUUID();
            UUID revisionId = UUID.randomUUID();
            nestedJdbc.update(
                    "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename,"
                            + " mime_type, file_size_bytes, duration_ms, checksum_sha256, uploaded_by, status)"
                            + " VALUES (?, 'AUDIO', 'CONTENT', ?, ?, 'revoked.mp3', 'audio/mpeg', 10000, 5000,"
                            + " '00000000000000000000000000000000000000000000000000000000000000dd', ?, 'READY')",
                    revokedMediaId,
                    SEED_BUCKET,
                    revokedKey,
                    SEED_USER);
            nestedJdbc.update(
                    "INSERT INTO content_items (id, content_type, created_by, access_revoked_at,"
                            + " access_revoke_reason) VALUES (?, 'QUESTION', ?, CURRENT_TIMESTAMP,"
                            + " 'Copyright takedown')",
                    itemId,
                    SEED_USER);
            nestedJdbc.update(
                    "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version,"
                            + " snapshot, status, created_by) VALUES (?, ?, 1, 1, '{}'::jsonb,"
                            + " 'DRAFT', ?)",
                    revisionId,
                    itemId,
                    SEED_USER);
            nestedJdbc.update(
                    "INSERT INTO revision_media_refs (revision_id, media_id, usage_role)"
                            + " VALUES (?, ?, 'STIMULUS')",
                    revisionId,
                    revokedMediaId);
            try {
                assertThat(nestedContentEvents.mediaPlaybackLocation(revokedMediaId)).isEmpty();
                verify(storage, never()).signGet(anyString());
            } finally {
                nestedJdbc.update(
                        "DELETE FROM revision_media_refs WHERE revision_id = ?", revisionId);
                nestedJdbc.update("DELETE FROM content_revisions WHERE id = ?", revisionId);
                nestedJdbc.update("DELETE FROM content_items WHERE id = ?", itemId);
                nestedJdbc.update("DELETE FROM media_assets WHERE id = ?", revokedMediaId);
            }
        }
    }
}
