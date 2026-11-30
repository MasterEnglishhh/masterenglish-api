# MVP M06 — Kết quả, thống kê và sổ lỗi

Ngày chốt: 2026-11-29. Trạng thái: **người dùng đã duyệt và yêu cầu triển khai toàn bộ**. Bằng chứng kiểm thử và review được ghi riêng trong [02-acceptance-evidence.md](02-acceptance-evidence.md).

Đã kiểm tra độc lập khả năng triển khai: giải quyết xong semantics topicId và budget timezone lookup; không còn blocker sản phẩm cần hỏi thêm ngoài lượt duyệt cả bộ này.

## 1. Mục tiêu và ủy quyền

Người dùng đã chọn **backend đủ 9 chức năng M06 và hợp đồng API cho frontend**, gồm cả M06.05 và M06.09 vốn gắn P1 trong bảng SRS. Sau khi duyệt bộ tài liệu này, triển khai trọn plan, tự xử lý chi tiết kỹ thuật trong phạm vi đã chốt, kiểm thử và review cuối; không mở lại câu hỏi sản phẩm theo từng task.

- Spec: tệp này. HTTP/JSON: [01-api-contract.md](01-api-contract.md).
- Plan: [2026-11-29-m06-results.md](../superpowers/plans/2026-11-29-m06-results.md).
- Chỉ làm backend tại `masterenglish-api`. Không sửa repo web; cung cấp payload mẫu, lỗi và quy tắc consumer đủ để frontend tích hợp sau.
- Không tự commit, push, tạo PR, merge hoặc publish. Khi được giao triển khai, thực hiện tới khi mọi acceptance gate thuộc phạm vi pass hoặc có blocker môi trường được chứng minh.

## 2. Nguồn và baseline

Baseline thực thi: main `8283408075950b90eefd7d3255995e83f03b86e6`, PR #23, đã có M05/M08. Nhánh `feat/m06-results` đã fast-forward tới baseline này, không có thay đổi sản phẩm riêng trước khi lập spec.

| Nguồn | Căn cứ |
| --- | --- |
| `../../../docs/EnglishMaster_SRS_SDD.docx` tính từ tệp này, tức `D:/1.DH/n4k1/1.Adv-Server/pj-adv-sv/docs/EnglishMaster_SRS_SDD.docx` | §2.2.6 M06.01–.09; §4.2 snapshot; §4.3 sổ lỗi. |
| `D:/1.DH/n4k1/1.Adv-Server/pj-adv-sv/docs/MasterEnglishhh_Use_Case_Specification.docx` | UC09, UC11–13. |
| `../database/SCHEMA_CONTRACTS.md` | §5–7: snapshot, toàn nhóm, lifecycle, allocation, cỡ mẫu. |
| `../practice/CONTRACT.md`, `../m05/01-adrs-07-to-13.md`, `../m05/02-snapshot-json-schemas-v1.md` | API và ownership hợp nhất sau M05. |
| `../m05/tasks/T3-brief-results-module-and-attempt-sealing.md`, T4, T5, T7 cùng thư mục | Results sở hữu attempt; Learning sở hữu mistakes; event/idempotency/security. |
| Controller, DTO, repository, migration V25–V30 trên baseline | Phân biệt thiết kế với implementation thật. |

Ưu tiên tài liệu sửa gần nhất theo yêu cầu người dùng. Mtime đã quan sát: SRS 19/11 00:53:58, DB DOCX 19/11 00:52:54, use case 29/10 01:38:40; schema Markdown 19/11 16:11:22; T4 28/11 18:40:59; các tệp M05 cập nhật khi checkout 29/11. Ghi thêm provenance Git: schema `36ddc61`; T4 `c86a012`; hợp đồng/T5 `cab8bdb`. Mtime checkout không phải bằng chứng tác giả vừa đổi nội dung; explicit supersession T0 → T3/T4/T5 và code M05 giải quyết các mô tả lịch sử còn nằm trong tài liệu.

Các quyết định bổ sung ở §4–11 là **đề xuất kỹ thuật của người lập spec**, chưa quy thành lời người dùng đã duyệt. Khi bộ này được duyệt, chúng là nguồn thống nhất cho M06. Không chép ngược số migration cũ hoặc route SRS cũ vào code.

## 3. Đủ 9 chức năng nghĩa là gì

| Mã | Kết quả phải có | Tái sử dụng / bổ sung |
| --- | --- | --- |
| M06.01 | Lịch sử cá nhân, phân trang, thời gian, category, Part, topic, trạng thái, source. | Mở rộng `GET /attempts`, không tạo `/attempts/history`. |
| M06.02 | Xem kết quả và từng câu, thời gian, sai/bỏ trống, stimulus/transcript/media hợp lệ. | Giữ engine và `/attempts/{id}/results` M05; thêm regression/contract còn thiếu. |
| M06.03 | Tổng quan, Listening/Reading và 7 Part, accuracy, cỡ mẫu và kỳ. | Aggregate từ snapshot/answer đã chấm. |
| M06.04 | Topic grammar và vocabulary, allocation/multi-label rõ ràng, bucket chưa phân loại. | Metadata lịch sử đã ghim; không tạo taxonomy mới. |
| M06.05 | Xu hướng ngày/tuần, so sánh kỳ trước cùng độ dài. | Dữ liệu thật, không giả điểm hoặc suy diễn TOEIC 990. |
| M06.06 | Sai/bỏ trống tự tạo/làm mới sổ lỗi sau submit; delivery lặp không cộng lại. | Nâng listener Learning hiện có, giữ ID. |
| M06.07 | Sổ lỗi cá nhân lọc trạng thái/category/Part/topic, phân trang, biết câu nào còn luyện được. | API mới thuộc Learning. |
| M06.08 | Attempt mới từ lỗi được chọn, nội dung hiện hành hợp lệ, toàn nhóm TOEIC, giữ kết quả gốc. | Source MISTAKES của engine Results/Practice hiện có. |
| M06.09 | OPEN → IMPROVING → RESOLVED, sai lại OPEN; đúng thứ tự thực tế, kể cả event muộn. | Rebuild projection từ lịch sử đã chấm; nâng cấp dữ liệu M05. |

Ngoài phạm vi: giao diện web, API quản trị sổ lỗi, sửa tay/xóa lỗi, xóa lịch sử, bảng xếp hạng, export báo cáo, dự báo điểm TOEIC, câu hỏi AI, grader mới, SRS/flashcard mới, sửa toàn bộ hiệu năng M05. Các API học từ vựng/SRS hiện có vẫn độc lập.

## 4. Các quyết định đã giải quyết trước khi lập plan

| ID | Quyết định |
| --- | --- |
| D01 | Làm đủ .01–.09, không để xu hướng/lifecycle thành phase sản phẩm khác. |
| D02 | Results sở hữu attempt/snapshot/answer/report; Learning sở hữu mistakes và liên kết attempt nguồn lỗi; Practice kiểm tra nguồn hiện hành và seal. |
| D03 | Giữ route và JSON M05; thay đổi response cũ chỉ thêm field. Không thêm alias `/history`, `/review`, engine hay kho snapshot thứ hai. |
| D04 | Kỳ báo cáo dùng ngày địa phương; khoảng ngày đóng ở API, chuyển thành `[from 00:00, to+1 00:00)` theo ZoneId. |
| D05 | Stats mặc định 30 ngày kể cả hôm nay; tối đa 366 ngày. Lịch sử không truyền kỳ giữ all-time có phân trang. |
| D06 | TIME_LIMIT tính theo `effective_finished_at`; loại IN_PROGRESS/ABANDONED khỏi stats/lifecycle. |
| D07 | `accuracyPercent = HALF_UP(100 * correct / total)`; wrong chỉ câu đã chọn sai, unanswered tách riêng. Sổ lỗi coi cả hai là sai. |
| D08 | Topic lấy snapshot. Grammar allocation dùng cột snapshot `topic_id`; các category khác lấy UUID string nhỏ nhất trong `meta.topic_ids`; rỗng vào bucket chưa phân loại. Multi-label ghi vào mọi topic đã ghim. |
| D09 | Vocabulary “topic” dùng đúng `meta.topic_ids` hiện có; không dùng deck membership hiện tại, không gọi word sense là topic. Dữ liệu chưa được gắn topic vẫn được đếm ở bucket chưa phân loại. |
| D10 | Đúng từ **mọi source attempt đã chấm** đều tiến lifecycle, không chỉ MISTAKES. Đây là lựa chọn theo schema contract sửa mới hơn SRS §4.3. |
| D11 | Chỉ thứ tự `(effective_finished_at, attempt_id)` quyết định lifecycle. UUID tie-break theo thứ tự PostgreSQL; Java dùng UUID string, không dùng `UUID.compareTo`. |
| D12 | MISTAKES chọn rõ 1..100 mistake IDs cùng category lịch sử. Chọn tất cả, không random/cắt; mở rộng toàn nhóm, trần 200 câu thực tế. Không nhận questionCount. |
| D13 | Start MISTAKES atomic: một nguồn được chọn không hợp lệ → 409, không âm thầm bỏ một phần. API danh sách đánh unavailable để FE bỏ chọn. |
| D14 | Nguồn luyện lại phải có category hiện hành trùng category snapshot sai gần nhất; đổi revision hợp lệ được dùng, đổi category đánh unavailable. |
| D15 | Có thể luyện lại lỗi RESOLVED. Không nhận mutation trực tiếp trạng thái từ client. |
| D16 | Mistakes eventual consistency theo registry sự kiện M05; submit không đợi listener. Báo cáo Results đọc trực tiếp dữ liệu đã commit, không phụ thuộc projection mistakes. |
| D17 | Upgrade backfill từ toàn bộ lịch sử đã chấm, giữ mistake ID/createdAt hiện có; không chỉ áp lifecycle cho attempt tương lai. |
| D18 | Agent được tự quyết tên helper nội bộ, câu SQL/index tối thiểu và chia file trong ranh giới này; không hỏi lại cho các lựa chọn tương đương. |

## 5. Lịch sử và chi tiết

- Mọi endpoint LEARNER; lấy user từ principal, không nhận userId để chọn chủ dữ liệu. Khác chủ → 404; 401/403 theo security hiện có.
- History giữ các field cũ và pagination chuẩn `PageResponse`; thêm raw counts/time/accuracy/partNumbers. Không đưa snapshot/key/media URL vào từng dòng.
- Thứ tự mới nhất: `historyAt DESC, id DESC`, trong đó submitted dùng `COALESCE(effective_finished_at, submitted_at)`, trạng thái khác dùng startedAt. Range filter dùng cùng historyAt; response trả historyAt để FE hiểu thứ tự.
- Part/topic filter chọn attempt có ít nhất một câu phù hợp. Thông tin của dòng vẫn là **toàn attempt**, không đổi totalCount theo bộ lọc.
- `partNumber` 1..7 ngầm chọn TOEIC nếu category vắng; category khác TOEIC + Part trả 400. Topic dựa snapshot meta (fallback cột topic_id với legacy).
- GET active giữ public shape ở mọi trạng thái. GET results chỉ SUBMITTED; chưa nộp/abandoned → 409 ATTEMPT_NOT_SUBMITTED. Deadline settlement và commit của M05 giữ nguyên.
- Kết quả đúng/sai/giải thích/stimulus chỉ đọc sealed snapshot. Thu hồi playback vẫn được Content thực thi; không bỏ kiểm tra revoke để làm media lịch sử phát được.
- Không tự sửa điểm/snapshot/history cũ theo ngân hàng hiện hành; media refs giữ nguyên và bảo vệ GC như M05.

## 6. Thời gian và thống kê

### 6.1. Quy ước chung

- Query `from`, `to`: ISO date; cùng có hoặc cùng vắng. `from <= to`, không có ngày tương lai so với timezone hiệu lực; tối đa 366 ngày kể cả hai đầu. Không ép mỗi ngày thành 24 giờ, phải đúng DST.
- `timezone` override phải thuộc resolver IANA chung `TimeZones`. Khi vắng, dùng `NotificationEvents.findLearnerTimezone(userId)` và fallback `Asia/Ho_Chi_Minh` giống Dashboard. Không thêm timezone mới vào Identity.
- Stats vắng from/to → today−29 đến today. History vắng from/to → all-time; timezone vẫn trả trong metadata báo cáo mới, history trả ISO instant.
- Category/source/Part/topic được áp dụng trước khi aggregate. Part/topic chọn các **câu** phù hợp trong stats, khác cách trả dòng toàn attempt của history.
- Với overview/parts/trends (view allocation), topicId lọc **attributed bucket**: Grammar dùng cột snapshot.topic_id; Vocabulary/TOEIC dùng topic UUID string nhỏ nhất trong meta. Với topics multi_label, topicId lọc membership/bucket multi-label. History/mistakes vẫn lọc bất kỳ frozen topic. Ví dụ tags[A,B], attributedA: history/mistakes?topicId=B có câu; overview?topicId=B và topics?view=allocation&topicId=B không có; topics?view=multi_label&topicId=B có câu. TOEIC+Part+topicId hợp lệ và dùng attribution metadata như trên, metadata rỗng không match.
- Mỗi snapshot trong mỗi attempt là một quan sát. Làm lại cùng câu ở attempt khác được tính thêm; không DISTINCT question_id xuyên lịch sử.
- Aggregate dùng `COALESCE(effective_finished_at,submitted_at)`, chỉ SUBMITTED. Không grade hoặc settle bài từ GET stats/history.
- Counts là integer không âm, duration là giây server. Stats không mẫu: count 0, accuracy null. Không trả accuracy 0 để ngụ ý người học sai toàn bộ khi chưa làm bài.
- `insufficientData = sampleSize < 20`, là nhắc số mẫu ít, không phải khẳng định thống kê có độ tin cậy 95%. Không tạo thuật toán điểm yếu mới; rule Dashboard ≥20 câu/30 ngày, <70% hiện có vẫn giữ.

### 6.2. Tổng quan và Part

- Overview trả số attempt đã nộp có câu khớp, total/correct/wrong/unanswered/accuracy và cỡ mẫu; Listening/Reading chỉ đếm TOEIC P1–4/P5–7. Không cộng hai nhóm này để đại diện mọi category khi đang xem ALL.
- Part báo cáo TOEIC, trả đủ 7 dòng kể cả Part chưa có mẫu. Nếu truyền partNumber, vẫn đủ 7 dòng với các Part ngoài bộ lọc count 0; metadata giữ bộ lọc.
- Không suy diễn thời gian từng Part/câu vì backend chưa ghi per-question duration. Chi tiết attempt giữ duration thật của M05.

### 6.3. Topic

- Endpoint cũ topics vẫn trả array và các field cũ, yêu cầu category GRAMMAR hoặc VOCABULARY, view allocation hoặc multi_label. Call cũ `GRAMMAR&allocation` không kèm range giữ all-time để tương thích; muốn kỳ 30 ngày FE phải gửi from/to rõ.
- Allocation Grammar dùng cột topic_id đã ghim; nếu thiếu ở dữ liệu legacy mới fallback topic nhỏ nhất trong meta, còn rỗng vào bucket null.
- Allocation Vocabulary dùng topic ID nhỏ nhất trong metadata đã ghim. Đây là attribution ổn định cho M06; không sửa snapshot cũ để thêm cột topic_id cho vocabulary.
- Multi-label đếm cùng câu ở mọi topic, một topic không đếm trùng cùng snapshot. Câu không có topic xuất hiện ở bucket `topicId=null, unclassified=true`.
- Không cộng tổng các topic multi_label làm overview. Tổng đúng cho toàn bộ là overview theo từng snapshot.
- Không join live topic/deck/word_sense relations để thay đổi mẫu lịch sử; DTO trả topicId, không bịa tên topic. Frontend lấy tên qua catalog nếu có, có fallback ID/chưa phân loại.

### 6.4. Xu hướng và so sánh

- Granularity DAY mặc định hoặc WEEK (tuần bắt đầu thứ Hai theo timezone). Đủ bucket trong range, kể cả ngày/tuần không có dữ liệu; bucket đầu/cuối tuần cắt tại biên range.
- Accuracy từng bucket tính từ tổng correct/total, không lấy trung bình phần trăm của các attempt.
- So sánh với kỳ ngay trước có cùng số ngày; không tự kéo dài kỳ vì thiếu dữ liệu. Không mẫu ở một trong hai kỳ → accuracyDeltaPoints=null; delta là điểm phần trăm, không phải phần trăm tăng trưởng.
- Trend không phải dự báo điểm; không score/scaled/estimated TOEIC990. Người học vẫn đối chiếu từng attempt qua history/results.

## 7. Sổ lỗi và lifecycle

### 7.1. Nguồn sự thật và thứ tự

- Nguồn sự thật là các câu đã chấm trong Results. Giữ nguyên `ResultsEvents.AttemptSubmitted`, `QuestionOutcome` và listener ID `learning.mistake-records`; không đổi event JSON hoặc thêm field primitive làm hỏng pending publication cũ.
- Listener xét toàn bộ question IDs trong event, gồm cả câu đúng. Khóa user qua Identity trước khi chạm projection/guard, cùng một transaction Learning; các listener cùng user được tuần tự hóa, user khác vẫn độc lập.
- Guard `mistake_processed_attempts` vẫn ghi mọi submitted attempt, kể cả toàn đúng. Duplicate guard → no-op.
- Learning gọi query công khai mới của Results để nhận **bulk ordered graded history** của các question ID bị ảnh hưởng, không đọc SQL/entity/repository Results trực tiếp. Tối đa 200 distinct IDs; không truncate lịch sử để tăng tốc.
- Fold thuần trong Learning theo question ID và tuple thời gian; wrong/unanswered đều là wrong. SQL query dùng LEFT JOIN answer slots để legacy chưa có answer vẫn coi unanswered.
- Correct trước lần wrong đầu tiên không tạo mistake. Sau wrong: correct1 → IMPROVING, correct2 → RESOLVED, correct tiếp giữ RESOLVED và tăng consecutiveCorrectCount. resolvedAt giữ thời điểm correct thứ hai; wrong mới xóa resolvedAt và reset consecutive 0.
- sourceAttempt/sourceSnapshot/metadata là lần wrong mới nhất theo tuple. lastEvaluatedAt là effective time cuối; lastEvaluatedAttemptId là tie-break cuối. Giữ lastProcessedAttemptId mang nghĩa event arrival như T5, không dùng nó để suy thứ tự.
- Retry/delivery muộn không tăng wrongCount lần nữa. Event cũ đến sau event mới vẫn fold từ cùng dữ liệu đã commit nên projection hội tụ.
- Failure listener rollback guard+projection, registry retry/dead-letter theo M05; không rollback submit. Không thêm queue/scheduler riêng.

### 7.2. Dữ liệu Learning

Giữ `status`, `consecutive_correct_count`, unique(user_id,question_id). Mở rộng additive:

- `source_snapshot_id`, `last_evaluated_at`, `last_evaluated_attempt_id`, `resolved_at`.
- Metadata từ snapshot wrong gần nhất: `category`, nullable `part_number`, `topic_ids UUID[]`, `question_prompt` nullable (public prompt, tối đa 500 ký tự cho preview), `display_number`.
- Không chép answer key/explanation/transcript/media signed URL vào Learning hoặc event.
- Unique(user_id,id); FK source tuple phải khớp user/attempt/snapshot/question. Trạng thái: OPEN/consecutive0/no resolvedAt; IMPROVING/consecutive1/no resolvedAt; RESOLVED/consecutive≥2/has resolvedAt.
- `attempt_source_mistakes` do Learning sở hữu, khóa `(attempt_id,mistake_id)`, có user_id; FK kép bảo đảm cùng chủ. Một dòng cho mỗi selected mistake, không cho các câu context tự mở rộng.
- Index phục vụ user/status/time/category/Part và topic filter; chỉ thêm index khi không trùng index sẵn có và có query dùng tới.

### 7.3. Danh sách và tính nhất quán

- API `GET /api/v1/learning/mistakes`. Default status ACTIVE = OPEN+IMPROVING; hỗ trợ ALL và từng trạng thái. Sort lastWrongAt DESC,id DESC, pagination chuẩn.
- Filters category/Part/topic lấy metadata frozen của lần wrong gần nhất, không live taxonomy. Unknown filter ID hợp lệ → danh sách rỗng, không dò xem ID của người khác có tồn tại.
- Trả IDs tham chiếu results, prompt public nếu có, counts, trạng thái, mốc thời gian và `canPractice`/`unavailableReason`. Không có prompt thì FE dùng displayNumber, không suy diễn transcript.
- Eligibility phải bulk qua Practice, không 1 query/call mỗi dòng. Reasons: SOURCE_UNAVAILABLE, CATEGORY_CHANGED; null khi luyện được. Không lộ chi tiết ngân hàng bị thu hồi.
- GET không tự repair hoặc replay event. Sau submit có thể chưa thấy thay đổi ngay; hợp đồng FE cho refresh, không hiển thị trạng thái giả. Test dùng await registry/condition có timeout, không sleep để mong event xong.

## 8. Luyện từ lỗi

1. Client `POST /api/v1/attempts`, source MISTAKES + distinct mistakeIds, mode PRACTICE, UUID Idempotency-Key. Không thêm `/mistakes/practice` wrapper.
2. Replay theo hash trước khi kiểm tra lại nguồn/ownership trạng thái hiện tại; giữ cùng attempt dù lỗi đã RESOLVED hoặc nguồn bị thu hồi sau lần tạo trước.
3. Với request mới, Results lấy owned mistake references qua LearningEvents; thiếu/bất kỳ khác chủ → 404 chung. Cùng một category lịch sử, kể cả chọn RESOLVED. Không trộn grammar/vocabulary/TOEIC trong một attempt.
4. Practice xác nhận nguồn hiện hành, revision, loại câu/renderer/grader/media, archive/revoke, category như D14. Nếu là câu trong nhóm TOEIC, lấy nhóm hiện hành nguyên vẹn có chứa câu đó. Không seal một mảnh của group.
5. Gom các selected mistake trỏ cùng group thành một unit; không lặp question. Unit order theo UUID string tăng dần; children theo group position. Không cache personalized ownership/eligibility bằng cache dùng chung không có user.
6. Mọi selected source phải hợp lệ. Nguồn hỏng → 409 MISTAKE_SOURCE_UNAVAILABLE, IDs lỗi chỉ là IDs owned trong chính request. Expanded total>200 → 409 MISTAKE_EXPANSION_LIMIT_EXCEEDED, không cắt nhóm. Cả hai không tạo attempt hoặc liên kết rác.
7. Trần selected IDs=100; tổng câu gồm context tối đa200. Deadline null, không có bài thi timed mới. Response totalCount là số câu thực tế; group đủ stimulus/refs/options theo pipeline M05.
8. Results dùng SnapshotBuilder/bulk writer hiện có; ghi source_config canonical mistakeIds để active/results có thể trả lại mà không đọc bảng Learning. Đồng bộ ghi liên kết qua LearningEvents trong chính transaction start.
9. Grading toàn attempt, gồm context, theo SINGLE_CHOICE_V1; outcome mọi câu ảnh hưởng sổ lỗi của câu đó nếu có. Không sửa attempt ban đầu. Câu chưa từng sai mà trả đúng không tạo record; context trả sai có thể tạo lỗi mới.

## 9. Nâng cấp và tương thích

- Chỉ migration mới, dự kiến V31 schema + V32 projection backfill; nếu main đã dùng số đó khi bắt đầu, lấy hai số tiếp theo, giữ nguyên semantics. Không sửa V1–V30 đã merge.
- Backfill bằng SQL migration thuộc hạ tầng schema được phép đọc bảng nguồn Results; runtime Learning vẫn bị boundary test cấm đọc bảng Results. Không thêm runtime bypass.
- Từ mọi SUBMITTED snapshot/answer: dựng metadata/lifecycle bằng đúng fold; COALESCE missing/NULL correctness là false, selectedOption null là unanswered. Không dùng live answer key hoặc dữ liệu câu hỏi ngân hàng.
- Giữ ID/createdAt các mistake hiện có, wrongCount tính lại từ nguồn thật; tạo record còn thiếu cho legacy submitted; không xóa record vì không tìm thấy nguồn — precheck phải báo và rollback migration.
- Backfill cả guard rows cho submitted attempt để pending event sau upgrade no-op an toàn, vì toàn bộ history đã được phản ánh. Giữ pending event JSON/listener ID để registry có thể hoàn tất delivery.
- Constraints bắt buộc được validate sau backfill, row count/source ownership không khớp thì fail migration. Hibernate validate giữ bật.
- Test nâng cấp từ V13 qua V30 tới M06 và V30 có dữ liệu đủ trạng thái, source republish/archive/change category; snapshot/answers/score/requestHash/study sessions không đổi.
- Cutover release không chạy đồng thời listener OPEN-only cũ và listener lifecycle mới. Dừng/drain node cũ trước migration/backfill rồi khởi động bản mới; không giả định rolling deploy tương thích. Không tự triển khai lên môi trường dùng chung trong task code.

## 10. Giới hạn kỹ thuật và hiệu năng

- Tái sử dụng Spring/Gradle/PostgreSQL/Jackson đang cài; không thêm dependency/framework, broker hay materialized analytics store.
- Reports aggregate ở SQL, không kéo toàn bộ snapshot JSON/answers về Java để tính dashboard. Runtime Learning history query phải batch theo 1..200 question IDs và fold chỉ phần cần thiết.
- Giữ budget M05 đang có trong `RoundTripBudgetTests`; cập nhật kỳ vọng chỉ khi thêm công việc M06 được giải thích, không xóa assertion để pass.
- Gate M06 (không tính auth/refresh): history ≤3 query gồm lookup timezone; mỗi endpoint aggregate mới ≤4 query gồm lookup timezone; mistakes page ≤8 query ở size20 và size100, số query không tăng theo số item; listener xử lý ≤200 question IDs bằng ≤6 SQL statement ngoài statement đọc history, không loop query từng question; start MISTAKES ≤20 SQL round-trip cho fixture 200 câu đã warm.
- Dataset kiểm query: tối thiểu 500 submitted attempt ×200 snapshot =100.000 quan sát một user, có topic đa nhãn và cả 7 Part; ghi elapsed/plan/budget ở acceptance evidence. Không áp một SLO latency mới chưa có căn cứ đo; báo cáo M05 hiện còn sign-off latency chưa đạt là phần tồn tại trước M06, không âm thầm ghi “đã đạt”.
- Không đổi scoring/graded result cũ, hash các source M05, behavior CAS, source/media locks hoặc private/public gating.

## 11. Tiêu chí nghiệm thu và ma trận kiểm thử

| Gate | Phải chứng minh |
| --- | --- |
| A01 | History filters count và items khớp; pagination stable; submitted/time-limit/active/abandoned đúng ngày, owner filter trước paging. |
| A02 | Results M05 public/private không regress; source republish/unpublish không đổi số câu/đáp án/key; media revoke vẫn chặn đúng. |
| A03 | Part đủ1..7; LC/RC/raw totals, unanswered/wrong, HALF_UP, zero sample/null và sample threshold19/20 đúng. |
| A04 | Topic allocation tổng không nhân đôi; multi-label có thể lớn hơn overview; vocabulary không tag có bucket null; đổi live metadata không viết lại lịch sử. |
| A05 | DAY/WEEK, DST23/25giờ, leap day, biên UTC/local, tuần cắt, kỳ trước rỗng, weighted accuracy và TIME_LIMIT xử lý muộn đúng. |
| A06 | All-wrong/blank, all-correct, duplicate submit/redelivery, failure/retry không cộng thêm lỗi hoặc mất guard. |
| A07 | IDOR với mistake/source/link, status/category/Part/topic, ACTIVE/ALL/empty, public preview và unavailable bulk. |
| A08 | MISTAKES same key khác thứ tự IDs vẫn replay; khác payload409; nguồn đổi sau start vẫn replay; group expansion/dedupe/200/201 và atomic rollback. |
| A09 | Wrong→correct→correct→wrong; correct từ source khác; correct trước wrong đầu; wrong đến muộn; effective time bằng nhau; concurrent overlapping events và resolvedAt đúng. |
| A10 | Upgrade V13/V30, existing IDs/pending JSON/guards, hash và snapshot unchanged; projection backfill đúng; migration invalid data rollback toàn bộ. |
| A11 | ArchitectureTests, LayerArchitectureTests, LearningSqlBoundaryTests; không import/SQL đọc implementation module khác. |
| A12 | Targeted tests, Python pronunciation tests và `spotlessCheck check bootJar --no-daemon` pass; query budgets/dataset evidence; toàn branch review và sửa findings thuộc scope. |

Definition of done: tất cả A01–A12 có bằng chứng thật trong `docs/m06/02-acceptance-evidence.md`, hợp đồng cũ không regress, plan tasks hoàn thành, không còn placeholder/mock/TODO trong chức năng M06, review không còn bug phải sửa. Không lấy việc viết spec hoặc CI xanh của baseline làm bằng chứng M06 đã xong.

## 12. Quyền tự quyết khi triển khai

Người triển khai tự sửa các lỗi và thiếu sót thuộc 9 chức năng, thêm/chỉnh test, refactor nhỏ cần thiết, đổi số migration nhánh chưa áp dụng nếu main có số mới, xử lý conflict có thể suy ra từ hợp đồng này. Không hỏi lại từng endpoint/helper/SQL/index.

Chỉ dừng để hỏi nếu phát hiện yêu cầu buộc phải: phá hợp đồng công khai ngoài thay đổi additive đã chốt, mất/sửa dữ liệu lịch sử gốc, thay đổi phạm vi backend sang frontend hoặc sửa module sản phẩm khác, hoặc một mâu thuẫn không thể giải quyết mà không đổi hành vi người dùng đã duyệt. Blocker môi trường phải thử đường local hợp lệ và ghi lệnh/lỗi; không báo “pass” khi chưa chạy.
