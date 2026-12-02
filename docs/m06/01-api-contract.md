# M06 — Hợp đồng API backend cho frontend

Ngày chốt: 2026-11-29. Trạng thái: đã duyệt cùng [spec](00-spec.md), triển khai trên nhánh `feat/m06-results`. Xem [bằng chứng nghiệm thu](02-acceptance-evidence.md); chưa phát hành lên main.

## 1. Quy tắc chung

- Base `/api/v1`; role LEARNER; user luôn từ session principal. Cookie/refresh/CSRF như M05. POST/PUT gửi CSRF; start/autosave gửi UUID `Idempotency-Key`.
- Datetime response ISO-8601 UTC, date query `YYYY-MM-DD`. UUID chuẩn; enum filter trim rồi uppercase, riêng view/granularity nhận các giá trị canonical được ghi dưới.
- Page: `{items,page,size,totalItems,totalPages,hasNext}`, page0 mặc định, size20 mặc định,1..100. Không gửi Spring Page JSON.
- `401 UNAUTHENTICATED`, `403 ACCESS_DENIED`, `404 RESOURCE_NOT_FOUND` cho ID thiếu/khác chủ; dữ liệu lọc không có →200 empty. Input sai →400 VALIDATION_ERROR; không đổi 404 thành403 để lộ tài nguyên người khác.
- ProblemDetail giữ type/title/status/detail/instance/code/traceId/errors; extra detail keys phải allowlist và kiểm kiểu qua ErrorCode/DetailKey. Không dùng extra `status` đè HTTP status.
- Cache-Control `private, no-store` cho các response lịch sử/report/mistakes/results chứa dữ liệu cá nhân; giữ redirect media M05 no-store.
- Query from/to cùng có hoặc cùng vắng, range đóng không tương lai và ≤366 ngày theo timezone; timezone IANA canonical. Stats mặc định30 ngày, history mặc định all-time, topics legacy mặc định all-time.

## 2. Các endpoint M05 giữ lại

| Method / path | Hành vi |
| --- | --- |
| GET `/attempts/{attemptId}` | ActiveAttemptResponse public ở mọi trạng thái; không key/correctness/explanation/transcript. |
| GET `/attempts/{attemptId}/results` | AttemptResultResponse snapshot đầy đủ sau SUBMITTED; deadline quá hạn được settle bằng protocol M05. Chưa submitted →409 ATTEMPT_NOT_SUBMITTED với attemptStatus. |
| PUT `/attempts/{attemptId}/answers/{snapshotId}` | CAS selectedOptionId/null + expectedVersion, Idempotency-Key, VERSION_CONFLICT như M05. |
| POST `/attempts/{attemptId}/submit` | Summary/resultsUrl M05, retry không chấm lần hai. |
| GET `/attempts/{attemptId}/media/{mediaAssetId}` | Owner/ref/visibility/revoke được kiểm trước signed302; không phát signed URL trong history/mistakes. |

Không tạo alias `/attempts/history`, `/attempts/{id}/review`, `/learning/mistakes/practice`.

## 3. Lịch sử — GET `/attempts`

Giữ query `status`, `sourceType`, `category`, `page`, `size`; thêm `from`, `to`, `timezone`, `partNumber`, `topicId`.

- status: IN_PROGRESS/SUBMITTED/ABANDONED hoặc vắng=all.
- sourceType: PRACTICE_SET/GRAMMAR_TOPIC/MIXED_GRAMMAR/**MISTAKES** hoặc vắng=all.
- category: GRAMMAR/VOCABULARY/TOEIC hoặc vắng=all. Part1..7 ngầm TOEIC khi category vắng, category khác + Part400.
- topicId: UUID; match bất kỳ topic đã ghim trong câu thuộc attempt; không filter theo ngân hàng hiện tại.
- from/to so với historyAt, sort historyAt DESC,id DESC. Part/topic chỉ chọn dòng; counts của dòng vẫn toàn attempt.

Ví dụ `GET /api/v1/attempts?category=TOEIC&partNumber=5&status=SUBMITTED&from=2026-11-01&to=2026-11-29&timezone=Asia/Ho_Chi_Minh&page=0&size=20`.

Mỗi item giữ nguyên toàn bộ field M05 và thêm:

```json
{
  "id": "uuid", "category": "TOEIC", "sourceType": "PRACTICE_SET",
  "sourceSetId": "uuid", "topicIds": [], "status": "SUBMITTED",
  "totalCount": 10, "correctCount": 7, "score": null,
  "startedAt": "2026-11-29T02:00:00Z", "submittedAt": "2026-11-29T02:15:00Z",
  "historyAt": "2026-11-29T02:15:00Z", "effectiveFinishedAt": "2026-11-29T02:15:00Z",
  "answeredCount": 9, "wrongCount": 2, "unansweredCount": 1,
  "accuracyPercent": 70, "durationSeconds": 900, "partNumbers": [5]
}
```

UUID placeholder trong ví dụ mang nghĩa type UUID, phải thay bằng UUID hợp lệ khi tạo fixture. Với active/abandoned: các field kết quả, effectiveFinishedAt/durationSeconds null; historyAt=startedAt. `partNumbers` sorted distinct hoặc[]; không query snapshot từng item. `score` cũ chỉ giữ semantics M05/legacy cho grammar/vocabulary; TOEIC luôn null, không thêm score vào endpoint report mới.

## 4. Report DTO và filters

Query chung cho overview/parts/trends: category?, sourceType?, partNumber?, topicId?, from?, to?, timezone?. Không nhận userId hoặc status; luôn chỉ SUBMITTED. Vắng category=ALL trong metadata response.

Các block dùng lại:

```text
Period { from:date, to:date, timezone:string,
         startInclusive:instant, endExclusive:instant }
Filters { category:"ALL"|"GRAMMAR"|"VOCABULARY"|"TOEIC",
          sourceType:string|null, partNumber:int|null, topicId:UUID|null }
Counts { attemptCount:long, questionCount:long, correctCount:long,
         wrongCount:long, unansweredCount:long, accuracyPercent:int|null,
         sampleSize:long, insufficientData:boolean }
```

`questionCount=correctCount+wrongCount+unansweredCount`, sampleSize=questionCount, insufficientData=sampleSize<20. accuracy HALF_UP(correct/total×100); không mẫu=null. attemptCount DISTINCT attempt có ít nhất một snapshot trong mẫu. Các số âm không hợp lệ, ngoại trừ accuracyDeltaPoints là hiệu có dấu.

Filters Part/topic áp dụng ở câu trước khi aggregate; metadata và Period mô tả đúng tập đã dùng. Không tính trung bình phần trăm từng attempt. Trong overview/parts/trends (allocation), topicId lọc attributed bucket: Grammar dùng snapshot.topic_id; Vocabulary/TOEIC dùng UUID string nhỏ nhất trong frozen meta.topic_ids, rỗng không match. TOEIC+Part+topicId hợp lệ theo quy tắc này. History/mistakes khác ở chỗ match bất kỳ membership.

### 4.1. GET `/attempts/statistics/overview`

```text
{ period:Period, filters:Filters, view:"allocation", totals:Counts,
  listening:Counts, reading:Counts }
```

listening chỉ TOEIC P1–4, reading chỉ TOEIC P5–7. Category khác TOEIC → hai block count0/null accuracy; category ALL có thể có totals lớn hơn tổng LC+RC. Không có per-Part duration suy đoán.

### 4.2. GET `/attempts/statistics/parts`

category vắng=TOEIC; category khácTOEIC400. Trả:

```text
{ period:Period, filters:Filters, view:"allocation",
  items:[ {partNumber:1, ...Counts}, ..., {partNumber:7, ...Counts} ] }
```

Đủ7 dòng theo số tăng dần. Part ngoài filter hoặc chưa có mẫu count0, accuracy null. Cỡ mẫu tính theo câu của đúng Part, không lấy tổng attempt làm mẫu số.

### 4.3. GET `/attempts/statistics/topics`

Giữ array response M05; category bắt buộc GRAMMAR/VOCABULARY, view bắt buộc allocation/multi_label. Thêm from/to/timezone và sourceType tùy chọn; không nhận partNumber vì hai category này không có TOEIC Part. topicId? lọc vào đúng bucket của view đang chọn nếu được truyền.

- Không from/to: all-time để giữ call grammar cũ. `period` trong mỗi item khi đó `{from:null,to:null,timezone:<zone>,startInclusive:null,endExclusive:null}`.
- from/to có: đúng window chung. Stats zero mẫu trả[]; không tạo topic giả.
- Item giữ `topicId,attemptCount,questionCount,correctCount,accuracyPercent,view`, thêm:

```text
{ topicId:UUID|null, attemptCount:long, questionCount:long, correctCount:long,
  accuracyPercent:int|null, view:"allocation"|"multi_label",
  wrongCount:long, unansweredCount:long, sampleSize:long,
  insufficientData:boolean, unclassified:boolean, period:PeriodOrAllTime }
```

Allocation Grammar: cột snapshot.topic_id. Vocabulary: UUID string nhỏ nhất trong meta.topic_ids. Multi-label: mọi distinct meta.topic_ids, không nhân đôi cùng topic/snapshot. Không có topic → null/unclassified=true, xếp cuối; các UUID bucket sort string tăng dần. Frontend không cộng item counts của multi_label thành overview. `topicId` hiện hành bị thu hồi vẫn có thể xuất hiện theo lịch sử; FE dùng fallback ID nếu catalog không trả tên.

Fixture chốt semantics: snapshot có tags[A,B], attributionA. Filter B ở allocation overview/topics không đếm snapshot; topics multi_label B có đếm; history/mistakes B có match. Không dùng membership cho overview nhưng dùng attributed bucket cho topics allocation.

### 4.4. GET `/attempts/statistics/trends`

Thêm `granularity=DAY|WEEK`, defaultDAY. Range tối đa366 ngày cho cả hai; week bắt đầu thứ Hai, cắt bucket tại biên window.

```text
{ period:Period, filters:Filters, view:"allocation", granularity:"DAY"|"WEEK",
  points:[ {from:date,to:date,...Counts} ],
  comparison:{ period:Period, current:Counts, previous:Counts,
               accuracyDeltaPoints:int|null } }
```

comparison.period là kỳ trước bằng số ngày, ngay trước from. Có đủ mọi bucket trong kỳ hiện tại theo thứ tự tăng dần; không có sample thì accuracy null. accuracyDeltaPoints=current.accuracy−previous.accuracy; thiếu một bên →null. Kỳ trước không bị range “không tương lai” chặn vì được server suy ra, vẫn đúng timezone/DST.

## 5. Sổ lỗi — GET `/learning/mistakes`

Query: `status=ACTIVE|ALL|OPEN|IMPROVING|RESOLVED` (defaultACTIVE), category?, partNumber?, topicId?, page?, size?. ACTIVE tương đương OPEN+IMPROVING. Không nhận state alias mới hoặc client userId. Part/category validation như history.

Response PageResponse. Item:

```text
{ id:UUID, questionId:UUID, category:string, partNumber:int|null,
  topicIds:UUID[], displayNumber:int, prompt:string|null,
  status:"OPEN"|"IMPROVING"|"RESOLVED",
  wrongCount:int, consecutiveCorrectCount:int,
  sourceAttemptId:UUID, sourceSnapshotId:UUID,
  lastWrongAt:instant, lastEvaluatedAt:instant, resolvedAt:instant|null,
  canPractice:boolean, unavailableReason:null|"SOURCE_UNAVAILABLE"|"CATEGORY_CHANGED" }
```

- prompt tối đa500 ký tự của public snapshot sai gần nhất; có thể null (ví dụ listening LABEL_ONLY). Không có key, đáp án, transcript hoặc signed URL.
- sourceAttempt/sourceSnapshot là lần sai mới nhất, không phải attempt đang retry. FE muốn xem lời giải gọi GET results của sourceAttempt rồi chọn sourceSnapshot.
- category/Part/topicIds là snapshot frozen. Availability xét nguồn hiện tại bằng batch; có thể thay đổi trước khi start, nên FE vẫn phải xử lý409.
- Sort lastWrongAt DESC,id DESC. Trạng thái eventual consistency; FE có loading/empty/error/retry thật, không giả OPEN ngay khi submit.

## 6. Start MISTAKES — POST `/attempts`

Mở rộng source DTO hiện có bằng optional `mistakeIds`. Các source M05 cấm field này khi non-null, để không âm thầm nhận payload sai. Các hash/source payload M05 phải giữ byte-for-byte semantics hiện tại.

```json
{
  "source": { "type": "MISTAKES", "mistakeIds": ["uuid-1", "uuid-2"] },
  "mode": "PRACTICE"
}
```

- Idempotency-Key UUID bắt buộc. IDs1..100 distinct/non-null, canonical sort lowercaseUUID; đảo thứ tự IDs vẫn cùng hash. Duplicate ID400, không tự dedupe input để che lỗi.
- mode vắng tương đương PRACTICE. questionCount, practiceSetId, topicId, topicIds phải vắng/null. Không nhận category để client tự ghi đè loại nguồn.
- Ownership kiểm tất cả IDs cho request mới, một ID thiếu/khác chủ →404 chung. Một category, hỗ trợ chọn record RESOLVED. Nếu trộn category →400 VALIDATION_ERROR.
- Nguồn invalid bất kỳ →409 MISTAKE_SOURCE_UNAVAILABLE; không tạo phần hợp lệ trước. Toàn nhóm TOEIC current revision được mở rộng, questionCount thực tế≤200. Một group chỉ xuất hiện một lần.
- Expanded>200 →409 MISTAKE_EXPANSION_LIMIT_EXCEEDED, không truncate. Untimed PRACTICE, totalCount gồm cả các câu context.
- Trả201 ActiveAttemptResponse khi tạo,200 khi replay; Location như M05. SourceResponse thêm `mistakeIds:UUID[]`; với source khác trả[] (additive). Response source.topicIds giữ semantics hiện tại, không nhét mistake IDs vào field đó.
- MISTAKES source_config lưu canonical selected IDs; GET active/results đọc lại cùng IDs mà không query bảng Learning. History sourceType filter nhận MISTAKES.
- Replay trước eligibility: cùng key/body luôn cùng attempt; khác body409 IDEMPOTENCY_CONFLICT. Không thay hash cũ hoặc tạo lại snapshot khi source đổi.
- Chấm toàn bộ câu/context; dùng API answer/submit/results/media M05. Không có API mutation state/xóa lỗi.

### Lỗi bổ sung

| Code/status | Details allowlist | Ý nghĩa |
| --- | --- | --- |
| MISTAKE_SOURCE_UNAVAILABLE /409 | requestedCount:int, availableCount:int, unavailableMistakeIds:UUID[] | Counts là số selected mistakes hợp lệ, **không phải** tổng câu sau group expansion. IDs chỉ trong request và đã thuộc user. |
| MISTAKE_EXPANSION_LIMIT_EXCEEDED /409 | expandedQuestionCount:int, maxQuestionCount:int | maxQuestionCount=200; không đưa đề vượt cap cho client. |

Các lỗi existing start/CAS/limit/rate-limit giữ mã hiện có. Eligibility lúc GET không thay thế validation transaction start.

## 7. Hợp đồng module cần bổ sung (chưa tồn tại trên baseline)

Các interface dưới đây là **đích mới của plan**, không phải method đang có để gọi ngay.

### ResultsEvents → Learning

```java
List<GradedQuestionHistory> findGradedQuestionHistory(UUID userId, List<UUID> questionIds);
record GradedQuestionHistory(
    UUID questionId, UUID attemptId, UUID snapshotId, Instant effectiveFinishedAt,
    String category, Integer partNumber, List<UUID> topicIds,
    int displayNumber, String prompt, boolean correct, boolean unanswered) {}
```

≤200 distinct question IDs; only owned SUBMITTED rows, effective time fallback submittedAt, metadata từ snapshot, prompt giới hạn500, đúng thứ tự questionId/effectiveFinishedAt/attemptId. Có một row cho mỗi attempt/question dù unanswered legacy chưa có answer row. Không key/private content; List immutable. Không mở public HTTP truy vấn lịch sử question của user khác.

### LearningEvents → Results

```java
List<OwnedMistakeSource> findOwnedMistakeSources(UUID userId, List<UUID> mistakeIds);
record OwnedMistakeSource(UUID mistakeId, UUID questionId, String category) {}
void recordMistakeAttempt(UUID userId, UUID attemptId, List<UUID> mistakeIds);
```

Lookup hoặc record thiếu ownership →404 chung. Record chạy MANDATORY trong start transaction; composite FKs/unique bảo vệ chủ và retry. Query không đọc bảng Results; record chỉ ghi bảng Learning, FK schema kiểm attempt.

### PracticeEvents → Results/Learning

```java
Map<UUID, MistakeAvailability> assessMistakeSources(List<MistakeQuestionRef> questions);
record MistakeQuestionRef(UUID questionId, String category) {}
record MistakeAvailability(boolean canPractice, String unavailableReason) {}
MistakeSealResult prepareMistakeSeal(UUID requestId, String category, List<UUID> questionIds);
record MistakeSealResult(SealSource source, List<UUID> unavailableQuestionIds,
                         int expandedQuestionCount) {}
```

- assess là read-only bulk hint (page≤100); không gửi private content, không cần user vì caller đã kiểm ownership. Bao gồm mọi input question ID trong map.
- prepare chạy MANDATORY trong transaction start. Dùng source/media/group validation và lock order của Practice hiện có, mở rộng toàn nhóm, không thêm engine.
- source chỉ non-null khi mọi input source hợp lệ và expanded1..200. Nếu source invalid trả unavailableQuestionIds, source=null; nếu vượt cap source=null, expandedQuestionCount thực; không cần load private bodies cho payload đã vượt cap.
- Results map question IDs không hợp lệ về selected owned mistake IDs rồi ném HTTP error bên ngoài outcome phù hợp. Không lộ danh sách ngân hàng qua error.
- Facade event wrappers dùng ModuleEvents.request/EventReply đúng pattern hiện có, đúng một synchronous listener. Giữ nguyên event AttemptSubmitted serializable và listener ID đã lưu.

## 8. Hướng dẫn frontend cho lần tích hợp sau

- Repo web main đã kiểm tra là `8e9d39a`. `/learn/results` hiện phục vụ SRS vocabulary; không xóa trang/luồng đó khi bổ sung attempt results. TOEIC main hiện còn demo, nên chưa coi UI M06 đã tích hợp.
- `requestJson` hiện chỉ nhận method/body/signal; trước khi dùng start/autosave phải bổ sung hỗ trợ header Idempotency-Key ở shared transport, giữ key qua refresh/retry. Đây là việc FE ngoài plan backend này.
- Bộ lọc hiển thị timezone và kỳ đang dùng, reset page0 khi đổi filter; chặn response cũ ghi đè filter mới. Counts0 không hiển thị phần trăm giả; insufficientData hiển thị thông báo cỡ mẫu ít.
- Không cộng multi_label để làm tổng. Không gọi LC/RC correct count là điểm TOEIC. Accuracy delta dùng “điểm phần trăm”.
- Sổ lỗi có empty/loading/error/retry và unavailable state; chủ động refresh sau submit để chờ projection. 409 source unavailable phải giữ selection còn hợp lệ cho người học sửa lựa chọn, không tự gửi bài khác.
- Viết consumer theo contract này sau backend merge; không nối vào API dự kiến chỉ vì tài liệu đã tồn tại.
