package com.masterenglish.api.modules.notifications.service.impl;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.config.NotificationProperties;
import com.masterenglish.api.modules.notifications.entity.NotificationPreference;
import com.masterenglish.api.modules.notifications.repository.NotificationPreferenceRepository;
import com.masterenglish.api.modules.notifications.repository.NotificationRepository;
import com.masterenglish.api.modules.notifications.service.ContentNotificationService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class ContentNotificationServiceImpl implements ContentNotificationService {

    private static final UUID FIRST_KEY = new UUID(0, 0);

    private final ContentEvents content;
    private final IdentityEvents identity;
    private final NotificationPreferenceRepository preferences;
    private final NotificationRepository notifications;
    private final ReminderWriter writer;
    private final NotificationProperties properties;
    private final Clock clock;

    public ContentNotificationServiceImpl(
            ContentEvents content,
            IdentityEvents identity,
            NotificationPreferenceRepository preferences,
            NotificationRepository notifications,
            ReminderWriter writer,
            NotificationProperties properties,
            Clock clock) {
        this.content = Objects.requireNonNull(content);
        this.identity = Objects.requireNonNull(identity);
        this.preferences = Objects.requireNonNull(preferences);
        this.notifications = Objects.requireNonNull(notifications);
        this.writer = Objects.requireNonNull(writer);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int notifyDeckFirstPublished(UUID deckId, UUID revisionId, String title, String level) {
        return notifyFirstPublished(deckId, revisionId, "DECK", title, level);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int notifyFirstPublished(
            UUID itemId, UUID revisionId, String contentType, String title, String category) {
        if (!Set.of("DECK", "GRAMMAR_LESSON", "PRACTICE_SET").contains(contentType)
                || !content.isItemActive(itemId)
                || content.snapshot(itemId, revisionId, contentType, false).isEmpty()) {
            return 0;
        }

        Instant now = clock.instant();
        boolean mailDeliverable = properties.mail().deliverable();
        int created = 0;
        UUID after = FIRST_KEY;
        while (true) {
            if (!content.isItemActive(itemId)) {
                break;
            }
            List<NotificationPreference> page =
                    preferences.findContentNotificationCandidates(
                            after, PageRequest.of(0, properties.schedulerBatchSize()));
            if (page.isEmpty()) {
                break;
            }
            after = page.getLast().getUserId();
            created +=
                    dispatchPage(page, itemId, contentType, title, category, mailDeliverable, now);
        }
        if (created > 0) {
            log.info("Created {} CONTENT_NEW notifications for content {}", created, itemId);
        }
        return created;
    }

    private int dispatchPage(
            List<NotificationPreference> page,
            UUID itemId,
            String contentType,
            String title,
            String category,
            boolean mailDeliverable,
            Instant now) {
        Map<UUID, NotificationPreference> deliverablePrefs = new HashMap<>();
        List<String> expectedKeys = new ArrayList<>();
        for (NotificationPreference pref : page) {
            boolean wantsEmail = pref.isEmailEnabled() && mailDeliverable;
            if (!pref.isInAppEnabled() && !wantsEmail) {
                continue;
            }
            deliverablePrefs.put(pref.getUserId(), pref);
            expectedKeys.add(ReminderWriter.contentNewKey(pref.getUserId(), contentType, itemId));
        }
        if (deliverablePrefs.isEmpty()) {
            return 0;
        }

        Set<UUID> existingUsers =
                notifications
                        .findExistingDedupeKeys(deliverablePrefs.keySet(), expectedKeys)
                        .stream()
                        .map(NotificationRepository.UserDedupeKey::getUserId)
                        .collect(Collectors.toSet());
        deliverablePrefs.keySet().removeAll(existingUsers);
        if (deliverablePrefs.isEmpty()) {
            return 0;
        }

        Map<UUID, String> eligibleLearners =
                identity.findActiveLearnerEmails(deliverablePrefs.keySet());
        int created = 0;
        for (Map.Entry<UUID, String> recipient : eligibleLearners.entrySet()) {
            NotificationPreference pref = deliverablePrefs.get(recipient.getKey());
            if (pref == null) {
                continue;
            }
            String emailRecipient =
                    pref.isEmailEnabled() && mailDeliverable ? recipient.getValue() : null;
            if (writer.createContentNew(
                    recipient.getKey(),
                    itemId,
                    contentType,
                    title,
                    category,
                    pref.isInAppEnabled(),
                    emailRecipient,
                    now)) {
                created++;
            }
        }
        return created;
    }
}
