package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents.BundleIssue;
import com.masterenglish.api.common.events.ContentEvents.BundleResult;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Gửi duyệt, duyệt và xuất bản cả bộ đề trong một lần. */
@Service
class ContentBundleService {

    private final ContentItemRepository items;
    private final ContentRevisionRepository revisions;
    private final ContentAuthoringService authoring;
    private final ContentSnapshots snapshots;
    private final IdentityEvents identity;
    private final TransactionTemplate transaction;

    ContentBundleService(
            ContentItemRepository items,
            ContentRevisionRepository revisions,
            ContentAuthoringService authoring,
            ContentSnapshots snapshots,
            IdentityEvents identity,
            TransactionTemplate transaction) {
        this.items = items;
        this.revisions = revisions;
        this.authoring = authoring;
        this.snapshots = snapshots;
        this.identity = identity;
        this.transaction = transaction;
    }

    private record Member(ContentItem item, ContentRevision revision) {
        BundleIssue issue(String message) {
            String code =
                    item.getExternalKey() != null ? item.getExternalKey() : item.getId().toString();
            return new BundleIssue(item.getId(), item.getContentType(), code, message);
        }
    }

    BundleResult submit(UUID setId, UUID actorId) {
        List<Member> members = members(setId);
        List<Member> drafts = withStatus(members, "DRAFT");
        transaction.executeWithoutResult(
                status ->
                        drafts.forEach(
                                member ->
                                        authoring.submitForReview(
                                                member.revision().getId(), actorId)));
        return new BundleResult(true, drafts.size(), List.of());
    }

    BundleResult publish(UUID setId, UUID actorId) {
        List<Member> pending =
                members(setId).stream()
                        .filter(m -> !"PUBLISHED".equals(m.revision().getStatus()))
                        .toList();
        List<BundleIssue> issues = preflight(pending, actorId);
        if (!issues.isEmpty()) {
            return new BundleResult(false, 0, issues);
        }
        Member[] current = new Member[1];
        try {
            // shortcut: một transaction cho cả bộ (khoảng 250 mục);
            // chuyển sang job nền nếu request quá chậm.
            transaction.executeWithoutResult(
                    status -> {
                        for (Member member : pending) {
                            current[0] = member;
                            if ("IN_REVIEW".equals(member.revision().getStatus())) {
                                authoring.approve(
                                        member.revision().getId(), actorId, "Duyệt cả bộ đề");
                            }
                        }
                        // Nhóm trước (câu con trỏ về nhóm), rồi câu hỏi, cuối cùng là bộ đề
                        for (String type : List.of("QUESTION_GROUP", "QUESTION", "PRACTICE_SET")) {
                            for (Member member : pending) {
                                if (type.equals(member.item().getContentType())) {
                                    current[0] = member;
                                    publishIfStillApproved(member, actorId);
                                }
                            }
                        }
                    });
        } catch (BusinessException ex) {
            return new BundleResult(false, 0, List.of(current[0].issue(ex.getMessage())));
        }
        return new BundleResult(true, pending.size(), List.of());
    }

    /** Nhóm dạng cũ tự xuất bản câu con, nên câu đó có thể đã PUBLISHED trước lượt của nó. */
    private void publishIfStillApproved(Member member, UUID actorId) {
        ContentRevision now = revisions.findById(member.revision().getId()).orElseThrow();
        if (!"PUBLISHED".equals(now.getStatus())) {
            authoring.publish(now.getId(), actorId);
        }
    }

    private List<BundleIssue> preflight(List<Member> pending, UUID actorId) {
        List<BundleIssue> issues = new ArrayList<>();
        boolean systemAdmin = identity.isSystemAdmin(actorId);
        for (Member member : pending) {
            String status = member.revision().getStatus();
            if ("DRAFT".equals(status)) {
                issues.add(member.issue("Còn là bản nháp, hãy gửi duyệt cả bộ trước."));
                continue;
            }
            if ("IN_REVIEW".equals(status)
                    && !systemAdmin
                    && actorId.equals(member.revision().getCreatedBy())) {
                issues.add(member.issue("Bạn không thể tự duyệt nội dung do chính mình soạn."));
                continue;
            }
            // Câu trong nhóm và bộ đề chỉ kiểm tra được sau khi phần chúng trỏ tới đã xuất bản
            boolean independent =
                    "QUESTION_GROUP".equals(member.item().getContentType())
                            || ("QUESTION".equals(member.item().getContentType())
                                    && !data(member.revision()).path("group").isObject()
                                    && !isGroupedPart(data(member.revision())));
            if (independent) {
                authoring
                        .validateRevision(member.revision().getId())
                        .errors()
                        .forEach(error -> issues.add(member.issue(error.message())));
            }
        }
        return issues;
    }

    private static boolean isGroupedPart(JsonNode data) {
        int part = data.path("part_number").asInt();
        return "TOEIC".equals(data.path("category").asText())
                && (part == 3 || part == 4 || part == 6 || part == 7);
    }

    /** Bộ đề, nhóm, câu lẻ và câu con của nó, mỗi mục kèm revision mới nhất. */
    private List<Member> members(UUID setId) {
        Member set = member(setId);
        if (!"PRACTICE_SET".equals(set.item().getContentType())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Mục này không phải bộ đề.");
        }
        Map<UUID, Member> found = new LinkedHashMap<>();
        JsonNode data = data(set.revision());
        JsonNode units = data.path("entries").isEmpty() ? data.path("items") : data.path("entries");
        for (JsonNode unit : units) {
            if (unit.hasNonNull("question_id")) {
                add(found, UUID.fromString(unit.path("question_id").asText()));
            } else if (unit.hasNonNull("group_id")) {
                UUID groupId = UUID.fromString(unit.path("group_id").asText());
                Member group = add(found, groupId);
                for (JsonNode child : data(group.revision()).path("children")) {
                    add(found, UUID.fromString(child.path("question_id").asText()));
                }
                revisions
                        .findQuestionIdsNamingGroup(groupId.toString())
                        .forEach(id -> add(found, id));
            }
        }
        found.put(setId, set);
        return List.copyOf(found.values());
    }

    private Member add(Map<UUID, Member> found, UUID itemId) {
        return found.computeIfAbsent(itemId, this::member);
    }

    private Member member(UUID itemId) {
        ContentItem item =
                items.findById(itemId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Content item not found: " + itemId));
        ContentRevision latest =
                revisions.findByContentItemIdOrderByVersionNoDesc(itemId).stream()
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Content item has no revision: " + itemId));
        return new Member(item, latest);
    }

    private JsonNode data(ContentRevision revision) {
        return snapshots.data(revision.getSnapshot());
    }

    private static List<Member> withStatus(List<Member> members, String status) {
        return members.stream().filter(m -> status.equals(m.revision().getStatus())).toList();
    }
}
