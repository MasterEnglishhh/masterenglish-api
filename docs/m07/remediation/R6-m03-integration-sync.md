# R6 · Đồng bộ Backend M03 vào M07

## Git và migration

Working tree backend ban đầu sạch, `m7` và `origin/m7` cùng ở `7c651fcd4d74e6c75f4817d89d48a740f34cee55`. Fetch xác nhận `origin/main` ở `599ea088` và `origin/dev` ở `b8ff69ca4e850442c42737fbfe90a890677c9f14`. Tạo `backup/m7-before-m03-sync` tại HEAD trước khi chạy `git merge --no-commit --no-ff origin/dev`. M03 đi vào qua `7873e663` và merge PR #27 `b8ff69ca`.

Git tự phối hợp hai thay đổi chung ở `ErrorCode.java` và `BusinessErrorContractTests.java`. Không phát sinh conflict cần xử lý tay. Diff của 31 tệp M03 khớp `origin/dev`, ngoại trừ hai tệp trên có cả hợp đồng M07. `DECK_NOT_STUDIED` trả 409 cùng các mã M06/M07 hiện có.

Đối chiếu thư mục Flyway với HEAD `m7` trước merge và diff của M03 với nhánh gốc. Có 32 phiên bản duy nhất, đến `V33__ai_tutor.sql`. V31 và V32 của M06 cùng V33 của M07 giữ nguyên. PostgreSQL cho regression được tạo qua Testcontainers. Database demo dùng lịch sử V31 AI độc lập được giữ riêng với cơ sở dữ liệu test.

## Tương thích Vocabulary Practice và AI Tutor

- Learning giữ bộ lọc lịch sử theo `wordSenseId`, xác minh learner đã học deck và chính sách `SM2_3BTN_V1`. Practice giữ lọc theo `deckId`, availability, số câu do learner chọn, điều kiện bốn phương án với câu dịch và media hợp lệ với câu nghe. Results giữ số câu trong idempotency hash và seal chính xác đề đã chọn.
- M07 lấy mode từ snapshot đã nộp cho Vocabulary. Với `LISTEN_AND_CHOOSE`, response nêu rõ AI chỉ dùng dữ liệu chữ đã seal và báo khi snapshot thiếu transcript. Khâu chiếu context chỉ gửi metadata văn bản của material. Quyền nguồn và media vẫn được kiểm tra trước reserve và dispatch như R1.
- Truy vấn deck recommendation cũ tham chiếu `deck_words.word_id`, trong khi projection membership dùng `word_sense_id`. Truy vấn nay khớp đúng sense từ snapshot qua `catalog_visible_deck_senses` và `catalog_visible_senses`. Deck đã archive, thu hồi quyền truy cập hoặc chỉ chứa nghĩa khác của cùng một từ không xuất hiện.
- `AiTutorIntegrationTests.explainsSubmittedSelectableVocabularyWithoutChangingLearningData` đi qua API học deck, availability, chọn số câu, idempotency, seal, trả lời, submit, explain và feedback. Fixture dùng `TRANSLATE_EN_VI`, `TRANSLATE_VI_EN`, `STANDARD` điền từ và `LISTEN_AND_CHOOSE`. Case kiểm tra chặn attempt chưa nộp, sai owner, nguồn chưa cấp quyền, không truyền đáp án giả mạo hay media credential, gợi ý deck đúng sense và bảo toàn điểm, snapshot, Word Review, SRS và Mistake Projection. Ca M06 `explainsSubmittedMistakeRetryWithoutChangingTheProjection` tiếp tục thuộc suite.
- R1–R4 duy trì workflow phân quyền, projection v2, sanitization, preflight và quota. M08 tiếp tục quản lý publish/revoke và quyền media qua hợp đồng hiện có.

## Kết quả kiểm thử

Regression tập trung đạt trong 3 phút 42 giây với 123 ca, 122 đạt, 0 lỗi và 1 browser smoke opt-in bị skip. Các suite gồm Vocabulary Review, Learning Progress, Unified Engine, Practice Catalog, Prepare Seal, Source Integrity, Business Error Contract, AI Tutor, Tutor Context và Architecture/Layer Architecture.

Quality gate `.\gradlew.bat spotlessCheck check bootJar --no-daemon` đạt trong **33 phút 34 giây**. Tổng hợp 192 báo cáo XML ghi nhận **1.222 ca, 1.214 đạt, 0 lỗi và 8 skip**. `bootJar` tạo `build/libs/app.jar`. Các suite M03, M06, M07 R1–R4, M08 và Spring Modulith đều đạt. Regression gồm PostgreSQL mới và các đường nâng cấp hiện có, trong đó có V30 → V32 → V33. Tám ca skip gồm một browser smoke M07 xuyên frontend cần opt-in và bảy ca `ProposedDatabaseSchemaTests` đã disable từ baseline. Kiểm thử đợt này sử dụng deterministic mock, HTTP loopback và PostgreSQL Testcontainers.

Harness offline dùng `aitutor-v2` và ghi 9/9 JSON hợp lệ, 6/6 lượt có đáp án tham chiếu khớp nhãn chuẩn và qua validator. Chất lượng giải thích bằng provider thật vẫn cần một đợt xác minh riêng.

## Trạng thái bàn giao

Fetch cuối xác nhận `origin/dev` vẫn là `b8ff69ca` và trùng `MERGE_HEAD`. `HEAD` vẫn là `7c651fcd`, trùng với `origin/m7` và nhánh backup. `git diff --check` và `git diff --cached --check` đạt. Không có conflict marker hoặc tệp unmerged. Bản merge đã stage và sẵn sàng tạo merge commit trên backend `m7`.

## Danh sách tệp thay đổi

<details>
<summary>36 tệp trong bản merge so với HEAD ban đầu</summary>

```text
docs/m07/VERIFICATION.md
docs/m07/remediation/R6-m03-integration-sync.md
docs/practice/CONTRACT.md
docs/vocabulary/CONTRACT.md
src/main/java/com/masterenglish/api/common/error/ErrorCode.java
src/main/java/com/masterenglish/api/common/events/LearningEvents.java
src/main/java/com/masterenglish/api/common/events/PracticeEvents.java
src/main/java/com/masterenglish/api/config/ApplicationWarmupRunner.java
src/main/java/com/masterenglish/api/modules/learning/controller/LearningProgressController.java
src/main/java/com/masterenglish/api/modules/learning/repository/UserWordProgressRepository.java
src/main/java/com/masterenglish/api/modules/learning/repository/WordReviewRepository.java
src/main/java/com/masterenglish/api/modules/learning/service/LearningProgressService.java
src/main/java/com/masterenglish/api/modules/learning/service/impl/LearningEventHandler.java
src/main/java/com/masterenglish/api/modules/learning/service/impl/LearningProgressServiceImpl.java
src/main/java/com/masterenglish/api/modules/practice/controller/PracticeSetController.java
src/main/java/com/masterenglish/api/modules/practice/dto/request/PracticeSetQuery.java
src/main/java/com/masterenglish/api/modules/practice/dto/response/PracticeSetAvailabilityResponse.java
src/main/java/com/masterenglish/api/modules/practice/repository/PracticeSetRepository.java
src/main/java/com/masterenglish/api/modules/practice/service/QuestionSelectionService.java
src/main/java/com/masterenglish/api/modules/practice/service/impl/PracticeCatalogServiceImpl.java
src/main/java/com/masterenglish/api/modules/practice/service/impl/PracticeSetSnapshotValidator.java
src/main/java/com/masterenglish/api/modules/practice/service/impl/QuestionSelectionServiceImpl.java
src/main/java/com/masterenglish/api/modules/practice/service/impl/SourceIntegrityValidator.java
src/main/java/com/masterenglish/api/modules/results/dto/request/StartAttemptRequest.java
src/main/java/com/masterenglish/api/modules/results/service/impl/AttemptServiceImpl.java
src/main/java/com/masterenglish/api/modules/results/service/impl/TutorContextService.java
src/main/java/com/masterenglish/api/modules/vocabulary/repository/DeckRepository.java
src/test/java/com/masterenglish/api/VocabularyReviewIntegrationTests.java
src/test/java/com/masterenglish/api/common/error/BusinessErrorContractTests.java
src/test/java/com/masterenglish/api/m05/UnifiedEngineRegressionTests.java
src/test/java/com/masterenglish/api/modules/aitutor/AiTutorIntegrationTests.java
src/test/java/com/masterenglish/api/modules/learning/service/LearningProgressServiceTests.java
src/test/java/com/masterenglish/api/modules/practice/controller/PracticeSetCatalogTests.java
src/test/java/com/masterenglish/api/modules/practice/service/PrepareSealTests.java
src/test/java/com/masterenglish/api/modules/practice/service/impl/MistakeSealLimitTests.java
src/test/java/com/masterenglish/api/modules/practice/service/impl/SourceIntegrityValidatorTests.java
```

</details>
