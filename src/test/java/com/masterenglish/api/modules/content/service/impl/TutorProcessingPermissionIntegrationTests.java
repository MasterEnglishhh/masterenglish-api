package com.masterenglish.api.modules.content.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.modules.content.service.ContentQueryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class TutorProcessingPermissionIntegrationTests {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ContentQueryService content;

    @Test
    void followsPinnedDependenciesAndFailsClosedForWithdrawnOrRevokedContent() {
        UUID actor = insertUser();
        UUID allowedSource = insertSource(actor, true);
        UUID root = insertRevision(actor, allowedSource, "QUESTION");
        UUID child = insertRevision(actor, allowedSource, "QUESTION_GROUP");
        jdbc.update(
                "INSERT INTO revision_dependencies(parent_revision_id, relation_key, child_revision_id) VALUES (?, 'group', ?)",
                root,
                child);

        jdbc.update(
                "UPDATE content_revisions SET status='PUBLISHED',reviewed_at=now(), reviewed_by=?, published_at=now() WHERE id in (?,?)",
                actor,
                root,
                child);
        assertThat(content.isTutorProcessingAllowed(List.of(root), false)).isTrue();

        jdbc.update(
                "UPDATE content_sources SET ai_processing_allowed = false WHERE id = ?",
                allowedSource);
        assertThat(content.isTutorProcessingAllowed(List.of(root), false)).isFalse();

        jdbc.update(
                "UPDATE content_sources SET ai_processing_allowed = true WHERE id = ?",
                allowedSource);
        assertThat(content.isTutorProcessingAllowed(List.of(root), false)).isTrue();

        UUID childItem =
                jdbc.queryForObject(
                        "SELECT content_item_id FROM content_revisions WHERE id = ?",
                        UUID.class,
                        child);
        jdbc.update(
                "UPDATE content_items SET access_revoked_at = now(),access_revoke_reason='test' WHERE id = ?",
                childItem);
        assertThat(content.isTutorProcessingAllowed(List.of(root), false)).isFalse();
    }

    @Test
    void requiresIndependentPermissionForMediaOnPinnedDependency() {
        UUID actor = insertUser();
        UUID source = insertSource(actor, true);
        UUID mediaSource = insertSource(actor, false);
        UUID root = insertRevision(actor, source, "QUESTION");
        UUID child = insertRevision(actor, source, "QUESTION_GROUP");
        UUID media = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO media_assets(id,media_type,purpose,bucket,object_key,original_filename,
                    mime_type,file_size_bytes,duration_ms,checksum_sha256,source_id,uploaded_by,status)
                VALUES (?,'AUDIO','CONTENT','media-fixture',?,'fixture.mp3',
                    'audio/mpeg',1024,1200,?,?,?,'READY')
                """,
                media,
                media + ".mp3",
                "1".repeat(64),
                mediaSource,
                actor);
        jdbc.update(
                "INSERT INTO revision_media_refs(revision_id,media_id,usage_role) VALUES (?,?,'STIMULUS')",
                child,
                media);
        jdbc.update(
                "INSERT INTO revision_dependencies(parent_revision_id,relation_key,child_revision_id) VALUES (?,'group',?)",
                root,
                child);
        jdbc.update(
                "UPDATE content_revisions SET status='PUBLISHED',reviewed_at=now(),reviewed_by=?,published_at=now() WHERE id IN (?,?)",
                actor,
                root,
                child);

        assertThat(content.isTutorProcessingAllowed(List.of(root), true)).isFalse();
        jdbc.update(
                "UPDATE content_sources SET ai_processing_allowed=true WHERE id=?", mediaSource);
        assertThat(content.isTutorProcessingAllowed(List.of(root), true)).isTrue();
        jdbc.update(
                "UPDATE content_sources SET ai_processing_allowed=false WHERE id=?", mediaSource);
        assertThat(content.isTutorProcessingAllowed(List.of(root), true)).isFalse();
    }

    private UUID insertUser() {
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users(id,email,password_hash,first_name,last_name,status,email_verified_at) VALUES (?, ?, 'hash', 'AI', 'Test', 'ACTIVE', now())",
                userId,
                "ai-tutor-" + userId + "@example.test");
        return userId;
    }

    private UUID insertSource(UUID actor, boolean aiAllowed) {
        UUID sourceId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_sources(id,title,source_type,license_code,status,created_by,created_at,updated_at,ai_processing_allowed) VALUES (?, 'Licensed', 'SELF_AUTHORED', 'INTERNAL', 'ACTIVE', ?, now(), now(), ?)",
                sourceId,
                actor,
                aiAllowed);
        return sourceId;
    }

    private UUID insertRevision(UUID actor, UUID sourceId, String type) {
        UUID itemId = UUID.randomUUID();
        UUID revisionId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items(id,content_type,created_by,is_archived,created_at,updated_at) VALUES (?, ?, ?, false, now(), now())",
                itemId,
                type,
                actor);
        jdbc.update(
                "INSERT INTO content_revisions(id,content_item_id,version_no,schema_version,snapshot,status,created_by,created_at,updated_at) VALUES (?, ?, 1, 1, '{}'::jsonb, 'DRAFT', ?, now(), now())",
                revisionId,
                itemId,
                actor);
        jdbc.update(
                "INSERT INTO content_source_links(revision_id,source_id) VALUES (?, ?)",
                revisionId,
                sourceId);
        return revisionId;
    }
}
