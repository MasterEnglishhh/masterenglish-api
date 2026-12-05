package com.masterenglish.api.modules.admin.controller;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.events.VocabularyEvents.SenseOption;
import com.masterenglish.api.modules.admin.dto.request.ContentRefsRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tra cứu cho form soạn và màn duyệt, không cần vai trò LEARNER. */
@RestController
@RequestMapping("/api/v1/admin/content/lookup")
@PreAuthorize("hasRole('CONTENT_ADMIN') or hasRole('SYSTEM_ADMIN')")
public class AdminContentLookupController {

    private static final int SENSE_WORD_LIMIT = 10;

    private final ContentEvents content;
    private final GrammarEvents grammar;
    private final VocabularyEvents vocabulary;

    public AdminContentLookupController(
            ContentEvents content, GrammarEvents grammar, VocabularyEvents vocabulary) {
        this.content = content;
        this.grammar = grammar;
        this.vocabulary = vocabulary;
    }

    /** Chủ điểm ngữ pháp đã xuất bản: chỉ chúng được gắn vào bài học và câu hỏi. */
    @GetMapping("/topics")
    public ResponseEntity<List<GrammarEvents.VisibleTopicView>> topics() {
        return ResponseEntity.ok(grammar.listVisibleTopics());
    }

    /** Nghĩa của từ đã xuất bản, dùng cho bộ thẻ. */
    @GetMapping("/senses")
    public ResponseEntity<List<SenseOption>> senses(@RequestParam String q) {
        String query = q.strip();
        if (query.isEmpty() || query.length() > 100) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Từ khóa tìm phải có 1–100 ký tự.");
        }
        return ResponseEntity.ok(vocabulary.searchPublishedSenses(query, SENSE_WORD_LIMIT));
    }

    /** kind: ITEM (câu, nhóm, từ, chủ điểm...) hoặc SENSE; id không tìm thấy thì vắng. */
    public record RefView(UUID id, String kind, String type, String title, String status) {}

    @PostMapping("/refs")
    public ResponseEntity<List<RefView>> refs(@Valid @RequestBody ContentRefsRequest request) {
        List<RefView> out = new ArrayList<>();
        Set<UUID> rest = new HashSet<>(request.ids());
        for (ContentEvents.ItemView item : content.findContentItemsByIds(rest)) {
            out.add(new RefView(item.id(), "ITEM", item.type(), item.title(), item.status()));
            rest.remove(item.id());
        }
        vocabulary
                .getCardsBySenseIds(rest)
                .forEach(
                        (id, card) ->
                                out.add(
                                        new RefView(
                                                id,
                                                "SENSE",
                                                "WORD_SENSE",
                                                card.lemma() + " — " + card.meaningVi(),
                                                "PUBLISHED")));
        return ResponseEntity.ok(out);
    }
}
