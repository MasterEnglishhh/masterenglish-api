# R5 · Kiểm thử và sign-off backend

Baseline `35204d268f24c9095e448a6e284c3ad7744f2f2e`, nhánh `m7`. Đợt kiểm thử áp dụng cho thay đổi trong working tree.

## Kết quả 02/12/2026

`.\gradlew.bat spotlessCheck check bootJar --no-daemon` **BUILD SUCCESSFUL** trong 31 phút 36 giây. Đọc báo cáo XML của 192 suite ghi nhận 1.216 ca, 1.208 đạt, 0 lỗi và 8 skip. Bảy ca `ProposedDatabaseSchemaTests` đã disable ở baseline; một ca browser smoke M07 cần opt-in. JAR được tạo tại `build/libs/app.jar`. `git diff --check` đạt và thư mục migration không có diff.

- Kiến trúc Spring Modulith và layer architecture đạt. M06 Mistake API, Results report budget, nâng cấp V30/V32, M08 authoring và database/media regression đều đạt.
- M07 integration có 15 ca đạt và một browser smoke opt-in được skip. Các test context, prompt/output, HTTP mock, cấu hình và recursive permission đều đạt.
- Harness `synthetic-v1` với prompt `aitutor-v2` trả 9/9 JSON object đúng hình dạng. Cả 6 lượt có đáp án tham chiếu khớp nhãn chuẩn và qua validator, usage và chi phí mock bằng 0. Báo cáo tại `build/reports/aitutor/evaluation-v1.md`.

**Backend Remediation Verified.** Kết quả đủ điều kiện review và commit ở backend `m7`. Đợt đo dùng deterministic mock, HTTP loopback và PostgreSQL Testcontainers. Chọn provider/model production, live provider smoke, đánh giá groundedness và độ đúng giải thích bằng LLM thật, benchmark EC2, frontend integration và rollout còn chờ xác minh riêng.

## Tiêu chí và kiểm thử

| Task | Tiêu chí | Bằng chứng trong suite |
| --- | --- | --- |
| R1 | Default deny, chỉ SYSTEM_ADMIN, cấp/thu hồi có audit, update title/no-op giữ quyền, license/status làm mất quyền, ACTIVE không tự cấp lại | AiTutorIntegrationTests · lifecycle, concurrent source lock, security/replay |
| R1 | Kiểm tra quyền revision gốc, dependency và media; revoke giữa reserve và dispatch; ngăn replay và feedback | TutorProcessingPermissionIntegrationTests và AiTutorIntegrationTests |
| R2 | Grammar, Part 5, Part 6 blank/insertion, Part 7 đơn/đa tài liệu/bảng; anchor/null; thiếu refs/evidence; canonical answer và provenance; chỉ truy vấn một câu | TutorContextServiceTests, AiPromptAndOutputTests |
| R2 | Question ref không phải canonical evidence. Một lần republish sau submit không đổi snapshot, score hoặc Mistake Projection | AiPromptAndOutputTests, AiTutorIntegrationTests |
| R3 | Cùng email/các email khác nhau, options và canonical explanation, nested object/array, URL/secret/UUID/phone, option collision và dữ liệu injection | AiPromptAndOutputTests, OpenAiCompatibleAiGenerationTests |
| R3 | Payload qua HTTP loopback không chứa email gốc; source chưa cấp quyền chặn trước provider | OpenAiCompatibleAiGenerationTests, AiTutorIntegrationTests |
| R4 | Cấu hình sai không ngăn app khởi động, budget và byte độc lập, passage dài, HTTP body giữ nguyên sau prepare | AiPropertiesTests, OpenAiCompatibleAiGenerationTests |
| R4 | Preflight reject không tạo quota row hoặc gọi provider; cờ/quyền đổi sau reserve; same key với cùng/khác payload và trùng đồng thời; user/global quota | AiTutorIntegrationTests |
| R4 | Known/uncertain, usage sai, timeout, output sai, usage vượt reserve, lease và double finalization; transaction đã đóng trước provider | OpenAiCompatibleAiGenerationTests, AiTutorIntegrationTests |
| R5 | Kiến trúc Modulith, Practice/Results và M06 Mistake, M08 Content/Media/Audit, Flyway và Hibernate | ArchitectureTests, LayerArchitectureTests, M06MistakeApiTests, M06ReportBudgetTests, M06UpgradeTests và toàn bộ suite |

V33 giữ nguyên. M06UpgradeTests kiểm tra nâng cấp V30 → V32 → V33, xác thực checksum và so sánh dữ liệu attempt/answer/mistake qua các mốc. Các Spring Boot integration test tạo cơ sở dữ liệu V33 mới và xác thực Hibernate schema. Compatibility của dữ liệu M07 đã lưu được thực thi qua read/replay và không có DDL mới.

## Danh sách tệp thay đổi

<details>
<summary>Toàn bộ tệp backend và tài liệu</summary>

```text
.env.example
docs/database/DATA_DICTIONARY.md
docs/database/SCHEMA_CONTRACTS.md
docs/m07/01-architecture-decisions.md
docs/m07/02-ai-tutor-json-schemas-v1.md
docs/m07/CONTRACT.md
docs/m07/DEPLOYMENT.md
docs/m07/VERIFICATION.md
docs/m07/remediation/00-remediation-plan.md
docs/m07/remediation/R1-content-permission-lifecycle.md
docs/m07/remediation/R2-trusted-context-completion.md
docs/m07/remediation/R3-sensitive-data-sanitization.md
docs/m07/remediation/R4-token-budget-and-preflight.md
docs/m07/remediation/R5-backend-verification.md
src/main/java/com/masterenglish/api/common/ai/AiGeneration.java
src/main/java/com/masterenglish/api/common/events/ContentEvents.java
src/main/java/com/masterenglish/api/config/AiConfiguration.java
src/main/java/com/masterenglish/api/config/AiProperties.java
src/main/java/com/masterenglish/api/infrastructure/ai/AiProviderRequestLimits.java
src/main/java/com/masterenglish/api/infrastructure/ai/DeterministicMockAiGeneration.java
src/main/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGeneration.java
src/main/java/com/masterenglish/api/modules/admin/controller/AdminContentController.java
src/main/java/com/masterenglish/api/modules/admin/dto/request/UpdateAiProcessingPermissionRequest.java
src/main/java/com/masterenglish/api/modules/admin/service/AdminContentService.java
src/main/java/com/masterenglish/api/modules/admin/service/impl/AdminContentServiceImpl.java
src/main/java/com/masterenglish/api/modules/aitutor/entity/TutorCall.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiContextSanitizer.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiOutputValidator.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiPromptBuilder.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiRequestLedger.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/AiTutorServiceImpl.java
src/main/java/com/masterenglish/api/modules/aitutor/service/impl/TutorBudget.java
src/main/java/com/masterenglish/api/modules/content/entity/ContentSource.java
src/main/java/com/masterenglish/api/modules/content/repository/ContentRevisionRepository.java
src/main/java/com/masterenglish/api/modules/content/repository/ContentSourceRepository.java
src/main/java/com/masterenglish/api/modules/content/service/ContentAdminService.java
src/main/java/com/masterenglish/api/modules/content/service/ContentAuthoringService.java
src/main/java/com/masterenglish/api/modules/content/service/ContentQueryService.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentAdminEventHandler.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentAdminServiceImpl.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentAuthoringServiceImpl.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentEventHandler.java
src/main/java/com/masterenglish/api/modules/content/service/impl/ContentQueryServiceImpl.java
src/main/java/com/masterenglish/api/modules/results/service/impl/TutorContextService.java
src/main/resources/application.properties
src/main/resources/prompts/aitutor/system-v2.txt
src/test/java/com/masterenglish/api/config/AiPropertiesTests.java
src/test/java/com/masterenglish/api/infrastructure/ai/OpenAiCompatibleAiGenerationTests.java
src/test/java/com/masterenglish/api/modules/aitutor/AiTutorIntegrationTests.java
src/test/java/com/masterenglish/api/modules/aitutor/evaluation/AiTutorEvaluationHarnessTests.java
src/test/java/com/masterenglish/api/modules/aitutor/service/impl/AiPromptAndOutputTests.java
src/test/java/com/masterenglish/api/modules/content/service/impl/ContentQueryServiceImplTests.java
src/test/java/com/masterenglish/api/modules/content/service/impl/TutorProcessingPermissionIntegrationTests.java
src/test/java/com/masterenglish/api/modules/results/service/impl/TutorContextServiceTests.java
```

</details>
