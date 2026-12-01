# Kế hoạch remediation backend M07

Baseline nhánh `m7` và `origin/m7` tại `35204d268f24c9095e448a6e284c3ad7744f2f2e`, `origin/dev` tại `9e881a75` sau fetch. Working tree ban đầu sạch. Review hiện trạng từ Content/Admin, Results snapshot, AI prompt và transport/ledger. Thực hiện R1 đến R4 theo các invariant đã có, sau đó kiểm thử M07, kiến trúc, M06, M08 và Flyway ở R5.

- [R1 · Content permission](R1-content-permission-lifecycle.md)
- [R2 · Trusted context](R2-trusted-context-completion.md)
- [R3 · Sanitization](R3-sensitive-data-sanitization.md)
- [R4 · Budget và preflight](R4-token-budget-and-preflight.md)
- [R5 · Bằng chứng backend](R5-backend-verification.md)

Phạm vi là backend trên `m7`. Kiểm thử dùng fixture tổng hợp, deterministic mock, HTTP loopback và PostgreSQL Testcontainers. Việc chọn production model, đánh giá chất lượng và vận hành production thuộc giai đoạn sau.
