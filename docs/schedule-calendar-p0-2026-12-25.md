# Schedule/Calendar P0 idempotent — quyết định kiến trúc (2026-12-25)

Base: `origin/main@aff10cad`. Branch: `p0-schedule-20261225`.
Nhãn: own-decision (không có demo Enterprise cho generic schedule;
SLA/BPMN timer hiện hữu là bằng chứng nội bộ, không phải parity).

## Tham khảo open-source trước khi tự tạo

| Nguồn | License | Bảo trì | Đánh giá | Quyết định |
|---|---|---|---|---|
| ical4j 4.5.2 (`org.mnode.ical4j:ical4j`) | BSD-3-Clause | Còn commit/release 2026, Java 11+, java.time ở 4.x | RRULE RFC 5545 là cơ học khó (BYDAY/BYMONTHDAY=-1/COUNT/UNTIL/DST); bundle nhỏ, dep: slf4j, commons-lang3/collections4 (kiểm bằng dependency:tree khi build) | **Adopt** qua adapter `domain/RecurrenceExpander` — module không lộ type ical4j ra api |
| db-scheduler (kagkarlsson) | Apache-2.0 | Release thường xuyên, Java 17+ | 1 bảng, claim `FOR UPDATE SKIP LOCKED`, heartbeat/lease, backoff; nhưng schema/occurrence/DLQ/tenant/RBAC/audit của ta phải tự dựng quanh nó, hai hệ bảng trùng nhau | **Không adopt nguyên khối**; adopt *mẫu* claim/lease/heartbeat, tự xây mỏng trên bảng occurrence của mình (CAS update theo status+lease, chạy cả H2/PG) |
| Quartz | Apache-2.0 | Lâu đời | 11 bảng QRTZ, cron (không RRULE), không DLQ/backoff sẵn, cluster lock `TRIGGER_ACCESS` | Loại |
| JobRunr | LGPL-3.0, Pro thương mại | Tốt | Tính năng cần (recurring/DLQ/dashboard) một phần ở Pro | Loại (license/chi phí) |
| ShedLock | Apache-2.0 | Tốt | Chỉ khoá, không có lịch/occurrence | Loại (thiếu cơ học) |
| FullCalendar Standard 6.1.22 (đã có trong frontend) | MIT | Tốt | Đã dùng cho CalendarElement | Tái dùng hệ thiết kế hiện hữu cho panel, không thêm thư viện lịch FE |

Tự tạo: lõi/schema/adapter — calendar giờ làm việc/ngày lễ/ngoại lệ,
effective period, cutoff, materialize có giới hạn, misfire policy,
retry/backoff/DLQ, idempotency ledger, tenant/RBAC/audit, API + UI.
Lý do: đây là hợp đồng sản phẩm (business-blind), không thư viện nào
cung cấp sẵn khớp tenant/RBAC/audit/Flyway của hệ thống.

## Module/class/folder/API (chốt trước code, theo architect-rules)

- Module platform mới `schedule`, package `com.example.spike.schedule`,
  artifact `spike-schedule`, nhóm `business-operations`.
  Phụ thuộc nội bộ: `kernel`, `security` (chỉ `security.api`).
  Không dùng `web.api.HeaderAccessService` / `audit.api.AuditTrail`
  vì PORT_CONSUMERS đóng băng; header parse bằng hằng kernel,
  audit ghi bảng append-only riêng `sched_audit` (carry-over: hợp
  nhất vào audit hash-chain cần architect duyệt consumer mới).
- `api`: `ScheduleActionHandler` (port handler), `ScheduleEffectLedger`
  (port idempotency), `ScheduleException`, hằng permission.
- `domain`: `RecurrenceExpander` (adapter ical4j), `WorkingCalendar`
  (giờ làm việc/holiday/exception, next-working), `SchedulePolicies`
  (misfire/cutoff/adjust/backoff thuần).
- `application`: `ScheduleService` (CRUD/materialize/cancel/reschedule),
  `ScheduleDispatcher` (claim/lease/retry/DLQ), `SchedulePermissions`.
- `infrastructure`: `JdbcScheduleStore`, `ScheduleSchemaInitializer`.
- `http`: `ScheduleController` `/api/schedules/**`.
- Bảng: `sched_calendar`, `sched_schedule`, `sched_occurrence`,
  `sched_effect`, `sched_audit` (Flyway V68 + initializer cho dev H2).
- Permission: `schedule:calendar:view|update|delete`,
  `schedule:schedule:view|update|delete|run`; role hệ thống mới
  `schedule-manager` (group `access-schedules`), admin thêm
  `schedule:*:*` (tenant đã seed: seeder không ghi đè admin cũ —
  carry-over ghi rõ, role mới vẫn được tạo).

## Ngữ nghĩa chốt

- Lưu RRULE + DTSTART local + IANA zone; occurrence lưu UTC instant
  + local wall-clock. DST gap: dời tiến theo java.time (02:30→03:30);
  overlap: lấy lần đầu (offset sớm), chạy một lần.
- Materialize theo horizon (mặc định 30 ngày, trần 366), trần
  500 occurrence/lần; idempotent qua unique
  `(tenant, schedule_key, scheduled_for)` + idempotency key
  `tenant:schedule:instant`.
- Claim: CAS `PENDING/RETRY + lease hết hạn → CLAIMED(worker, lease)`;
  heartbeat gia hạn lease; worker chết → lease hết hạn, claim lại.
  Hiệu ứng exactly-once ở ledger: handler nhận idempotency key,
  `sched_effect` unique key — ghi trùng là no-op thành công.
- Retry: backoff mũ (base 30s, trần 1h, jitter tất định theo key),
  hết `maxAttempts` → `DEAD` (DLQ), requeue tay qua API/UI.
- Misfire khi occurrence quá hạn quá ngưỡng: `SKIP` (bỏ, ghi audit),
  `FIRE_ONCE` (chỉ lần mới nhất), `FIRE_ALL_CAPPED` (tối đa N lần).
- Cutoff: giờ local sau cutoff → `SHIFT_NEXT_WORKING_DAY` hoặc `SKIP`.
- Calendar bind: occurrence ngoài giờ làm việc → `NEXT_WORKING`
  (dời tới đầu giờ làm việc kế) / `SKIP` / `NONE`.
- Tenant fail-closed: mọi truy vấn theo tenant, chéo tenant = 404;
  không user = 401; không permission = 403 + audit deny.
- Bind Page/Form/Application tối thiểu thật: panel Lịch trình trong
  Design (UtilityView `schedule`) dùng API thật; element bind qua
  `POST /api/schedules/preview` (calendarKey + RRULE) cho
  CalendarElement/Form chọn lịch — xem carry-over nếu chưa gắn sâu
  vào schema element.
