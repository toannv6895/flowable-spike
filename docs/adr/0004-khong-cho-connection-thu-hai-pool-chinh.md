# ADR-0004: Không chờ connection thứ hai của pool chính khi đang giữ connection thứ nhất

Ngày: 2026-12-24. Người quyết: architect+dev đợt sửa pool deadlock
(start process concurrency 50, pool 30). Trạng thái: hiệu lực.
Xét lại: khi có outbox dùng chung cho after-commit side effect, hoặc
khi đo được hàng đợi after-commit tăng không hồi phục ở tải bền.

## Bối cảnh

Pool chính là tài nguyên hữu hạn dùng chung; một luồng đang giữ một
connection của pool chính mà chờ connection thứ hai của cùng pool sẽ
tự deadlock khi số luồng đồng thời đạt cỡ pool: mọi connection đều
đang bị giữ bởi một luồng đang chờ. Tăng pool chỉ dời ngưỡng.

Hai chỗ vi phạm còn lại sau đợt prod-blocker 2026-12-23 (audit join
transaction gọi, after-commit search/notification/SLA chuyển sang
executor):

1. `TenantDeployLock` (engineshared) mượn connection cho
   `pg_advisory_lock` từ pool chính và giữ suốt deploy/start/
   evaluate, trong khi công việc engine bên trong cần một connection
   pool chính nữa. Khóa JVM tuần tự hoá trong một tenant, nhưng
   nhiều tenant đồng thời (hoặc trộn deploy/start/evaluate) đạt cỡ
   pool là deadlock: holder giữ connection khóa, chờ connection làm
   việc không bao giờ trống.
2. Ba executor after-commit (SLA `AfterCommit`, notification, search)
   dùng hàng đợi bounded 512 + `CallerRunsPolicy`. Ở tải bền trên cỡ
   pool, luồng executor tự nó cũng đói connection vì luồng request
   giữ connection trong afterCommit; hàng đợi đầy thì CallerRuns chạy
   việc REQUIRES_NEW ngay trên luồng request trong afterCommit —
   đúng hình deadlock gốc, connection đã commit chưa trả pool mà đã
   chờ connection thứ hai.

## Quyết định

Hợp đồng: **không đường nào chờ connection thứ hai của pool chính
trong khi đang giữ một connection của pool chính.** Cụ thể:

1. Connection advisory-lock lấy từ pool riêng nhỏ (tối đa 8, timeout
   xếp hàng 60 giây) nhân bản cấu hình Hikari của pool chính — cùng
   database/credential, không mượn pool chính. Luồng chờ khóa không
   giữ connection pool chính nên pool chính luôn xả được. Datasource
   chính không phải Hikari (test/custom) giữ hành vi cũ mượn trực
   tiếp, có log cảnh báo. `engineshared` khai trực tiếp HikariCP
   (đã có runtime qua starter-data-jpa) + hàng
   `tools/arch/import-artifact.tsv` theo architect-rules §4; đây
   không phải cạnh module nội bộ mới, không ngoại lệ tầng.
2. Executor after-commit: hàng đợi không bounded, submit từ
   afterCommit không bao giờ chạy inline và không block luồng giữ
   connection gọi. Việc xếp hàng xả khi pool trống; không bỏ việc.
   Đánh đổi chấp nhận: tải vượt khả năng xử lý bền vững làm hàng đợi
   tăng bộ nhớ thay vì deadlock — thấy được qua độ dài hàng đợi,
   và là tín hiệu cần outbox/backpressure ở tầng nhận request,
   không phải lý do chạy inline trong afterCommit.

Ngoài phạm vi đợt này, ghi nhận carry-over: audit denied/failure
REQUIRES_NEW trong khi transaction gọi đã giữ connection vẫn là hình
connection-thứ-hai (chủ đích để audit sống qua rollback); sửa cần
quyết định ngữ nghĩa audit-trước-response, không tiện tay đổi.

## Hệ quả

- Start/deploy/evaluate đồng thời nhiều tenant ở concurrency vượt
  pool chính: xếp hàng ở khóa JVM/pool khóa, không giữ connection
  pool chính khi chờ; holder luôn lấy được connection làm việc.
- PostgreSQL thấy thêm tối đa 8 connection khóa mỗi node (idle 0,
  chỉ mở khi có deploy/start/evaluate trên PostgreSQL).
- Regression: `TenantDeployLockPoolTest` (pool chính 2, pool khóa 2,
  4 tenant đồng thời giữ khóa + mượn connection chính — hình cũ
  deadlock), `AfterCommitTest` + test app kiểm executor
  notification/search không CallerRuns/hàng đợi bounded.
