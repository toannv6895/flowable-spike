# SLA hai hệ — hardening lát A (2026-12-24)

Quyết định giữ nguyên: **giữ cả hai hệ + facade + hardening**, không cắt hệ cũ.

- Classic (`SlaInstanceEntity`): definition-driven reaction/completion due,
  escalation step, timer, suspend role/limit.
- Multilevel (`MlClockEntity`): clock độc lập CASE/STAGE/PROCESS/STEP/TASK,
  Goal/Deadline/Passed/Regulator, pause reason-code + approver, override
  extension có phê duyệt, urgency boost theo milestone.

## Lệch semantics trước lát A (đã kiểm chứng trên main `2962998`)

| Mặt | Classic | Multilevel | Hệ quả |
|---|---|---|---|
| Suspend/pause | suspend không lan sang clock | pause không lan sang instance | một hệ đóng băng, hệ kia vẫn breach/escalate |
| Reason/approver | reason tự do, không approver | reason đóng + note + approver >24h giờ hành chính | đường classic né anti-gaming |
| Resume sau breach | due đã qua không shift | deadline shift theo pause, có thể xoá breach | gaming bằng pause dài sau deadline |
| Extension | không có API | override approve chỉ dời deadline ML | timer classic vẫn breach ở due cũ |
| Escalation khi suspend | step không bắn, bắn sau resume | milestone nội bộ suppress, regulator vẫn bắn | (giữ — regulator là cam kết với cơ quan quản lý) |
| Urgency | điểm suy ra 0..100 cho Work | urgency lưu + boost riêng | hai con số không so được |

## Lát A đã làm

Nguồn sự thật dùng chung: `api/MlConstants` (reason set, ngưỡng
approver 24h, cap extension 30 ngày hành chính, thang urgency 0..100,
quy tắc milestone đã qua shift có cap) — đặt ở api phẳng của module
theo arch-gate, không thêm class api mới. `Phase1Constants` delegate
về `MlConstants.URGENCY_MAX`, tên hằng giữ nguyên.

Facade `MlClockLifecycleFacade` là seam đồng bộ cặp instance+clock:

1. Classic suspend/resume → pause/resume clock cặp **cùng transaction**
   (fail-closed: pause ML bị từ chối thì suspend classic rollback).
   `SuspendRequest` thêm `reasonCode` (validate closed set khi có),
   `note`, `approverId`, `plannedBusinessMinutes`; body rỗng của client
   cũ vẫn chạy, pause ML ghi reason `CLASSIC_SUSPEND` (không nằm trong
   closed set của REST ML — audit trung thực nguồn gốc).
   Auto-resume theo suspend limit: resume ML ở transaction riêng, lỗi
   (còn cần approver) ghi audit `ACTION_FAILED`, không rollback classic
   và không lặp timer.
2. ML pause/resume qua REST → suspend/resume instance cặp cùng
   transaction. Gate classic cấm suspend (definition/role) thì ML vẫn
   pause, ghi audit `CLOCK_SYNC classicSuspendSkipped=...` trên instance
   — lệch do policy thì hiện rõ, không im lặng.
3. Override approve → dời `completionDue` classic cùng lượng giờ hành
   chính (lịch classic), reschedule timer; instance đang suspend thì
   cộng vào remaining; breach đã ghi và urgency boost giữ nguyên.
4. Resume hai hệ: milestone đã qua tại thời điểm bắt đầu pause chỉ
   shift tối đa tới thời điểm bắt đầu pause (freeze giữ nguyên lượng
   overdue, pause dài không xoá được breach — khớp regression
   reopen-carried có sẵn); `breached=true` ngay trong lúc pause nếu
   deadline qua trước pause.
5. Escalation: `MlEscalationScheduler` dùng `slaClock` bean thay
   `Instant.now()` trực tiếp (fake-clock unify). Regulator khi pause
   giữ nguyên có chủ đích; classic không có khái niệm regulator.
6. Urgency Work: điểm = max(điểm suy ra classic, urgency ML của clock
   cặp theo task/subject), breakdown thêm `ML_CLOCK_URGENCY` khi floor
   thắng.

Pairing: suy từ scope/task/process/case như `coordinatesOf`. STAGE là
điểm yếu đã biết: clock scopeKey = stage definition id, instance chỉ
có stage instance id — sync chỉ khi đúng một stage clock/instance đang
active của case, nhiều stage song song thì skip + audit
(`SKIPPED_AMBIGUOUS_STAGE`). Không thêm cột pairing trong lát này để
tránh đụng migration song song của core generic; đó là carry-over.

CASE pause của ML vẫn propagate sang STAGE clock (semantics ML có sẵn,
không đổi); classic case suspend không cascade xuống task (quyết định
PRD cũ giữ nguyên) — hai quy tắc này vẫn khác nhau có chủ đích.

## Không làm trong lát A

- Không cắt hệ nào, không đổi schema/migration, không đổi SpEL/identity
  (đã đóng trước đó, giữ nguyên).
- Không thêm cột pairing coordinates lên `sla_instance` (carry-over).
- Duplicate-effect/at-least-once của pending signal là lát song song
  `sla-alo-*`, không đụng.
