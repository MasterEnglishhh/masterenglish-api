package com.masterenglish.api.modules.notifications.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.notifications.entity.Notification;
import com.masterenglish.api.modules.notifications.entity.NotificationDelivery;
import com.masterenglish.api.modules.notifications.entity.NotificationType;
import com.masterenglish.api.modules.notifications.entity.NotificationVisibility;
import com.masterenglish.api.modules.notifications.repository.NotificationDeliveryRepository;
import com.masterenglish.api.modules.notifications.repository.NotificationRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = {"notification.scheduler.enabled=true"})
class NotificationRetentionJobIntegrationTests {

    @Autowired private NotificationRetentionJob retentionJob;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationDeliveryRepository deliveryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transactionTemplate;

    @AfterEach
    void tearDown() {
        transactionTemplate.executeWithoutResult(
                status -> {
                    deliveryRepository.deleteAllInBatch();
                    notificationRepository.deleteAllInBatch();
                    userRepository.deleteAllInBatch();
                });
    }

    @Test
    void runPurge_deletesOldReadNotificationsAndDeliveriesRespectingFkConstraints() {
        User user =
                transactionTemplate.execute(
                        status -> {
                            Role learner = entityManager.find(Role.class, (short) 1);
                            User created =
                                    new User(
                                            "retention@example.com",
                                            passwordEncoder.encode("Password123!@#"),
                                            "Retention",
                                            "User");
                            created.addRole(learner);
                            created.markEmailVerified(Instant.now());
                            return userRepository.saveAndFlush(created);
                        });

        Instant oldTime = Instant.now().minus(120, ChronoUnit.DAYS);
        UUID[] ids =
                transactionTemplate.execute(
                        status -> {
                            Notification oldRead =
                                    new Notification(
                                            user.getId(),
                                            null,
                                            NotificationType.SYSTEM,
                                            NotificationVisibility.USER,
                                            "Old",
                                            "Old body",
                                            "/learn",
                                            "dedupe-old-" + UUID.randomUUID(),
                                            oldTime);
                            oldRead.markRead(oldTime);
                            Notification unread =
                                    new Notification(
                                            user.getId(),
                                            null,
                                            NotificationType.SYSTEM,
                                            NotificationVisibility.USER,
                                            "Fresh",
                                            "Fresh body",
                                            "/learn",
                                            "dedupe-fresh-" + UUID.randomUUID(),
                                            oldTime);
                            oldRead = notificationRepository.saveAndFlush(oldRead);
                            unread = notificationRepository.saveAndFlush(unread);

                            NotificationDelivery oldInApp =
                                    NotificationDelivery.inAppDelivered(oldRead.getId(), oldTime);
                            NotificationDelivery oldEmail =
                                    NotificationDelivery.emailPending(
                                            oldRead.getId(), "retention@example.com", oldTime);
                            oldEmail.markSent("msg-1", oldTime);
                            NotificationDelivery unreadInApp =
                                    NotificationDelivery.inAppDelivered(unread.getId(), oldTime);

                            deliveryRepository.saveAndFlush(oldInApp);
                            deliveryRepository.saveAndFlush(oldEmail);
                            deliveryRepository.saveAndFlush(unreadInApp);
                            return new UUID[] {
                                oldRead.getId(), unread.getId(), unreadInApp.getId()
                            };
                        });

        retentionJob.runPurge();

        assertThat(notificationRepository.findById(ids[0])).isEmpty();
        assertThat(notificationRepository.findById(ids[1])).isPresent();
        assertThat(deliveryRepository.findById(ids[2])).isPresent();
    }
}
