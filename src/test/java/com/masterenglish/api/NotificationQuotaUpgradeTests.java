package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

class NotificationQuotaUpgradeTests {
    @Test
    void upgradesV33WhilePreservingQueuedDeliveryAndUnfinishedPublication() {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var ds =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var sql = new JdbcTemplate(ds);
            Flyway.configure().dataSource(ds).target("33").load().migrate();
            UUID user = UUID.randomUUID(),
                    notice = UUID.randomUUID(),
                    delivery = UUID.randomUUID(),
                    event = UUID.randomUUID();
            sql.update(
                    """
                    INSERT INTO users(id,email,password_hash,first_name,last_name,status,email_verified_at)
                    VALUES (?,'upgrade-quota@example.test','fixture-only','Quota','Test','ACTIVE',now())
                    """,
                    user);
            sql.update(
                    """
                    INSERT INTO notifications(id,user_id,type,title,body,dedupe_key)
                    VALUES (?,?,'CONTENT_NEW','fixture','fixture','old-dedupe')
                    """,
                    notice,
                    user);
            sql.update(
                    """
                    INSERT INTO notification_deliveries(id,notification_id,channel,recipient_address,attempt_count)
                    VALUES (?,?,'EMAIL','upgrade-quota@example.test',1)
                    """,
                    delivery,
                    notice);
            sql.update(
                    """
                    INSERT INTO event_publication(id,publication_date,listener_id,serialized_event,event_type)
                    VALUES (?,now(),'notifications.deck-first-published','{}','com.masterenglish.api.common.events.ContentEvents$DeckFirstPublished')
                    """,
                    event);
            var deliveryBefore =
                    sql.queryForMap(
                            "SELECT status,attempt_count FROM notification_deliveries WHERE id=?",
                            delivery);
            var eventBefore = sql.queryForMap("SELECT * FROM event_publication WHERE id=?", event);
            var flyway = Flyway.configure().dataSource(ds).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(4);
            flyway.validate();
            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("37");
            assertThat(
                            sql.queryForMap(
                                    "SELECT status,attempt_count FROM notification_deliveries WHERE id=?",
                                    delivery))
                    .isEqualTo(deliveryBefore);
            assertThat(sql.queryForMap("SELECT * FROM event_publication WHERE id=?", event))
                    .isEqualTo(eventBefore);
            assertThat(
                            sql.queryForObject(
                                    "SELECT dispatch_started FROM notification_deliveries WHERE id=?",
                                    Boolean.class,
                                    delivery))
                    .isFalse();
            assertThat(
                            sql.queryForObject(
                                    "SELECT user_daily_email_limit FROM notification_quota_policy",
                                    Integer.class))
                    .isEqualTo(3);
            assertThatThrownBy(
                            () ->
                                    sql.update(
                                            "UPDATE notification_quota_policy SET user_daily_email_limit=-1"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }
}
