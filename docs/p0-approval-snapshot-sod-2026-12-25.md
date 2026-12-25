# P0 Approval snapshot / SoD — chốt kiến trúc + adopt-vs-build

Ngày: 2026-12-25. Base: `origin/main` = `aff10cad`. Branch: `p0-approval-20261225`.
Nhãn nguồn: **observed** = code hiện có trên base; **docs** = tài liệu thư viện;
**own-decision** = quyết định của cụm này (chưa có parity demo để đối chiếu —
demo tenant không có bề mặt approval generic tương đương).

## Hiện trạng (observed)

- `recordstore.api.RecordApprovalBinding` + `JdbcRecordApprovalBindings`:
  khai báo duyệt generic theo tenant (nhóm duyệt, scope theo đơn vị,
  hành động/chuyển trạng thái khi duyệt/từ chối/huỷ, hạn duyệt).
- `work.RecordApprovalWorkService`: đồng bộ bản ghi chờ duyệt → việc
  Flowable độc lập trong Work, `decide(approve|reject|cancel)` chạy hành
  động/chuyển trạng thái bằng danh tính người gọi, thông báo in-app.
- `frontend RecordApprovalPanel`: panel trong chi tiết việc.
- Thiếu (gap P0): snapshot nội dung bất biến + hash, chống sửa sau gửi,
  quorum, uỷ quyền, SoD enforce tại điểm quyết định (hiện chỉ loại người
  tạo khỏi danh sách resolve; `decide` chưa kiểm người gọi có phải người
  duyệt), request-changes, hết hạn/escalation, idempotency/race tại vote,
  audit quyết định.

## Tham khảo open-source / best practice (trước khi tự tạo)

| Nguồn | License | Đánh giá | Quyết định |
|---|---|---|---|
| Flowable OSS (đã adopt trong repo) — candidate user/group, multi-instance + completionCondition cho quorum, `TaskService.delegateTask` (docs) | Apache-2.0 | Đã là engine của dự án; quorum BPMN là pattern chuẩn. Nhưng việc duyệt bản ghi hiện là task độc lập không thuộc process, nên multi-instance không áp trực tiếp; mượn ngữ nghĩa (seat/quorum/completion) thay vì dựng process giả | **Adopt ngữ nghĩa**, không thêm dependency |
| Warm-Flow (dromara/warm-flow) — engine duyệt nhẹ, hội ký/phiếu ký/uỷ quyền/加签 | Apache-2.0 | Maintenance tốt nhưng là engine workflow thứ hai: 7 bảng + designer riêng, trùng Flowable, phá modular monolith + parity; bundle/kiến trúc không hợp | **Không adopt**; chỉ đối chiếu danh mục thao tác duyệt |
| RuleStone governance (rulestone.dxa.io.vn) — approval gắn content-hash, maker-checker, audit hash-chain | Chưa rõ license/immature, store in-memory, JDBC planned | Pattern hash-binding + four-eyes đúng bài toán snapshot; chưa đủ chín để làm dependency | **Adopt pattern**, tự tạo lõi |
| RFC 8785 JSON Canonicalization Scheme (JCS); thư viện erdtman/java-json-canonicalization | Apache-2.0 | Canonical hoá là cơ học khó; nhưng dữ liệu bản ghi đã typed (decimal là chuỗi), snapshot phải khớp đúng tập trường đã khai; thêm dependency phải qua `tools/arch/import-artifact.tsv` + ratchet. Canonicalizer tự tạo trên cây Jackson, sort key + chuẩn hoá số/chuỗi, có test vector | **Build nhỏ + test**, ghi nhận JCS là chuẩn tham chiếu; thay bằng thư viện khi cần chữ ký số liên hệ thống |
| SHA-256 (JDK `MessageDigest`) | — | Đủ cho tamper-evidence nội bộ | Adopt JDK |

Kết luận adopt-vs-build: không thêm dependency ngoài. Tự tạo lõi
snapshot/quorum/SoD/delegation trong module đã sở hữu binding
(`recordstore`), vì đây là schema + chính sách generic của dự án, không
có thư viện nào khớp hợp đồng bản ghi/ABAC/audit hiện có mà không kéo
engine thứ hai. Phần cơ học khó (engine việc, candidate, audit hash-chain,
phân quyền hàng/trường) đều tái dùng cái đã adopt.

## Chốt module / class / API / dependency (architect)

Theo `docs/architect-rules.md`: không module mới, không cạnh Maven mới.

- `modules/platform/recordstore` (platform) sở hữu lõi duyệt:
  - `api.RecordApprovalPolicy` — chính sách trong khai báo binding
    (quorum, snapshotFields, conflictUserFields, request-changes,
    expire/escalation, maker-checker, delegation). Trường mới ở cuối
    `RecordApprovalBinding`, null = mặc định tương thích ngược.
  - `api.RecordApprovals` — cổng lõi: `open`, `view`, `decide`,
    `closeExternal`, `sweep`, delegation CRUD. DTO lồng trong interface.
  - `domain.ApprovalSnapshotHasher` — canonical JSON + SHA-256 thuần.
  - `application.RecordApprovalService` — JDBC + luật SoD/quorum/
    delegation/expiry/idempotency, audit qua `AuditTrail` (recordstore
    đã là consumer trong PORT_CONSUMERS), hiệu ứng qua `RecordStore` +
    `RecordApprovalActions` cùng module.
  - `http.RecordApprovalController` — thêm by-record/decide/delegations.
- `modules/surface/work` là adapter: đồng bộ việc Flowable, gọi lõi khi
  tạo việc/quyết định, thông báo, đóng việc khi kết quả cuối. Work đã
  phụ thuộc recordstore/audit/notification/org/identity — không cạnh mới.
- Migration `V72__record_approval_snapshot.sql` (đổi số từ V68 vì main đã dùng V68-V71
  trên base; nếu main nhảy số khi merge, integrator đổi số).
  Service cũng create-if-not-exists cho profile dev không Flyway
  (cùng pattern V64).
- Frontend: `RecordApprovalPanel` hiển thị snapshot/quorum/vote/
  request-changes; element `operationsPanel` mode `approval` bind
  `approvalBindingKey` + `recordIdVariable` → API thật by-record/decide,
  thay timeline dữ liệu mẫu khi đã bind.

## Luật nghiệp vụ generic (own-decision, business-blind)

1. **Snapshot**: khi mở yêu cầu duyệt, đóng băng tập trường
   (`policy.snapshotFields` → `detailFields` → toàn bộ data), kèm
   typeKey/businessKey/status/rowVersion/maker/submitter; canonical JSON
   + SHA-256; `snapshotVersion` tăng theo (binding, record). Snapshot
   không sửa được (không có đường update). Khi quyết định, tính lại hash
   từ bản ghi hiện tại (đọc hệ thống, không qua masking của người gọi);
   lệch → `APPROVAL_SNAPSHOT_STALE`, từ chối vote, audit deny. Người
   duyệt luôn thấy đúng nội dung đã đóng băng (lọc theo quyền đọc trường
   của chính họ — trường ẩn vắng mặt).
2. **Quorum**: `ANY` (mặc định, tương thích cũ) / `ALL` / `N_OF_M` trên
   danh sách người duyệt đã đóng băng lúc mở (seat). Reject và
   request-changes: một vote là kết quả cuối (pattern phổ biến; ghi rõ
   own-decision). Không resolve được seat: nếu có `scopeField` →
   fail-closed không ai đủ điều kiện (giữ hành vi cũ); nếu không scope →
   đủ điều kiện theo nhóm duyệt, quorum hiệu lực hạ về ANY và view báo
   rõ `quorumMode` hiệu lực.
3. **SoD maker-checker**: người tạo (maker), người gửi/sửa cuối lúc
   snapshot (submitter), và user trong `conflictUserFields` không được
   duyệt/từ chối/yêu cầu sửa — kể cả qua uỷ quyền (cả người uỷ quyền lẫn
   người được uỷ quyền đều bị kiểm). `policy.makerChecker=false` tắt
   maker/submitter (không tắt conflict fields). Huỷ: maker hoặc người
   duyệt đủ điều kiện.
4. **Uỷ quyền**: theo tenant, có thời hạn bắt buộc (tối đa 90 ngày),
   phạm vi tuỳ chọn theo binding, thu hồi được, không chuyển tiếp
   (delegate của delegate không có hiệu lực), vote ghi cả seat
   (người uỷ quyền) lẫn voter thật; một seat chỉ vote một lần.
   Chỉ áp khi có seat đóng băng (group-mode không uỷ quyền — không kiểm
   chứng được nhóm của người uỷ quyền, fail-closed).
5. **Hết hạn/escalation**: quá `dueAt` → escalate một lần (thông báo
   người duyệt + `escalationGroups`); `policy.expireHours` +
   `onExpire=EXPIRE` → đóng yêu cầu `EXPIRED`, chạy `expireTransition`
   nếu khai. Decide sau hết hạn bị từ chối.
6. **Idempotency/race**: khoá hàng yêu cầu (`SELECT ... FOR UPDATE`,
   H2/PG), unique (request, seat) và unique (tenant, idempotencyKey);
   replay cùng khoá trả kết quả cũ; vote trùng seat khác quyết định →
   `APPROVAL_ALREADY_VOTED`. Hiệu ứng cuối (hành động/chuyển trạng thái)
   chạy cùng transaction với vote cuối.
7. **Tenant/RBAC/ABAC**: mọi truy vấn theo tenant; tenant khác/không có
   quyền đọc bản ghi → NOT_FOUND thống nhất; không đủ điều kiện duyệt →
   `APPROVAL_FORBIDDEN` + audit deny. RBAC bề mặt Work (`work:task:*`
   qua RbacSurfaceGate) giữ nguyên; eligibility + SoD là cổng quyết định.
8. **Audit**: category `RECORD_APPROVAL`, action
   OPEN/VOTE/APPROVE/REJECT/REQUEST_CHANGES/CANCEL/EXPIRE/ESCALATE/
   DELEGATE/DELEGATE_REVOKE/DENY, detail chứa snapshot hash (không chứa
   nội dung), qua hash-chain sẵn có.

## Carry-over đã biết

- Chữ ký số trên snapshot (JCS + JWS) — chưa làm, hash nội bộ là đủ P0.
- Reject quorum (nhiều phiếu từ chối mới đóng) — chưa làm.
- Uỷ quyền cho group-mode, uỷ quyền theo loại bản ghi/đơn vị — chưa làm.
- SLA clock riêng cho approval (hiện dueAt/escalation đơn giản) — nối
  SLA unify khi cắt hệ cũ.
