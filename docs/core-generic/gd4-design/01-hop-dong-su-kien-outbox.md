# GĐ4 — Hợp đồng sự kiện và outbox

Neo: kế hoạch §3.6 (sự kiện chuẩn, payload allowlist, actor, execution
id), §3.4 (bước phát sự kiện, `startProcess`/`signalEvent` qua outbox),
phụ lục chiếu (payload allowlist, dedup `event_id`).

## 1. Phong bì sự kiện (đóng băng, version hoá)

```jsonc
{
  "eventId": "uuidv7",            // ổn định qua mọi lần phát lại; khoá dedup phía nhận
  "eventType": "record.transitioned",
  "schemaVersion": 1,             // tăng khi payload đổi không tương thích; người tiêu thụ khai version chịu được
  "tenantId": "...",
  "aggregate": { "typeKey": "stockReceipt", "id": "uuid", "version": 7 },
                                  // version = row_version sau thay đổi; null với sự kiện không gắn bản ghi
  "occurredAt": "2026-12-24T02:00:00Z",  // clock_timestamp lúc ghi ý định trong giao dịch
  "actor": { "id": "...", "source": "ui|api|process|automation|schedule|agent|import|migration" },
  "executionId": "uuid|null",     // data_action_execution sinh sự kiện, nếu có
  "causationId": "eventId|null",  // sự kiện gây ra execution này (tự động hoá); gốc = null
  "correlationId": "uuid",        // chuỗi nghiệp vụ xuyên bề mặt; gốc tự sinh
  "depth": 0,                     // độ sâu chuỗi nhân quả, trần ở 04 §2
  "payload": { /* theo allowlist §3 */ },
  "payloadHash": "sha256:..."     // trên payload chuẩn hoá; replay/đối soát kiểm toàn vẹn
}
```

Quy tắc đóng băng: trường phong bì chỉ thêm, không đổi nghĩa; đổi nghĩa
= `schemaVersion` mới + người tiêu thụ cũ vẫn đọc được version cũ trong
thời gian giữ liệu outbox. Decimal trong payload là chuỗi JSON như mọi
API core. Không UUID/mã lỗi/thuật ngữ kỹ thuật lộ ra UI người dùng cuối
(kế hoạch §7) — phong bì là hợp đồng máy–máy và console vận hành.

## 2. Sự kiện chuẩn và sự kiện khai báo

Chuẩn (hệ thống sinh, không tắt được theo từng bản ghi; tắt theo
tenant+loại chỉ qua cấu hình vận hành có audit):

| Loại | Khi nào | Payload tối thiểu |
|---|---|---|
| `record.created` | Tạo bản ghi qua mọi đường ghi (CRUD/hành động/import) | trường allowlist sau tạo |
| `record.updated` | Sửa trường thường/computed đổi | `changedFields` + trước/sau allowlist |
| `record.deleted` / `record.restored` | Xoá mềm / khôi phục | lý do nếu có |
| `record.transitioned` | Đổi trạng thái vòng đời | `fromStatus`, `toStatus`, `transitionKey` |
| `record.movement.appended` | Mỗi dòng biến động GĐ3 commit | đích, trường, delta, số dư sau, kind, chứng từ nguồn |
| `record.rollup.changed` | Giá trị rollup đổi do nguồn | trường, trước/sau, nguồn gây đổi |

Khai báo: hành động publish khai `emits: [{eventType, payload mapping}]`;
payload mapping là biểu thức trên `$record/$input/$step`, type-check khi
publish, trần kích thước payload (mặc định 16 KB, governor). Sự kiện
khai báo mang namespace loại hành động (`<actionKey>.<tên>`) để không
đụng sự kiện chuẩn/hệ khác.

Một execution sinh nhiều sự kiện: thứ tự trong execution là thứ tự bước;
mọi sự kiện cùng `executionId`, `aggregate.version` tăng đơn điệu theo
bản ghi. Rollback execution = không sự kiện nào tồn tại (ý định ghi cùng
giao dịch) — đây là bất biến B8 của GĐ3 mở rộng sang sự kiện.

## 3. Payload allowlist và phân quyền trường

- Mặc định payload chỉ gồm id/loại/version/trường đổi tên; giá trị
  trước/sau chỉ cho trường nằm trong allowlist của loại bản ghi
  (khai ở định nghĩa loại, mặc định: trường không `sensitive`, không
  trường biến động/rollup trừ sự kiện chuyên của chúng ở §2).
- Trường `sensitive` (GĐ5) **không bao giờ** vào payload sự kiện/chiếu,
  kể cả khi allowlist khai nhầm — validator publish chặn khai đó.
  Trước GĐ5, allowlist là cổng duy nhất và phải ghi rõ là điểm cắm,
  không tuyên bố đã đóng phân quyền trường.
- Không đổ toàn bộ JSONB (kế hoạch §3.6): payload lớn là rò dữ liệu +
  phình outbox + người tiêu thụ phụ thuộc ngầm vào trường không khai.
- Người tiêu thụ nội bộ (tự động hoá) đọc thêm dữ liệu qua executor với
  phạm vi quyền của chính nó, không mượn payload làm đường vòng phân
  quyền.

## 4. Đăng ký người tiêu thụ

```jsonc
{
  "consumerKey": "automation:leave-approved-notify", // ổn định, duy nhất theo tenant
  "kind": "eventRegistry|automation|projection|externalCall|processSignal",
  "eventTypes": ["record.transitioned"],
  "filter": "$event.aggregate.typeKey == 'leaveRequest' && $event.payload.toStatus == 'APPROVED'",
  "ordering": "perAggregate",     // perAggregate | none; none chỉ cho chiếu/báo cáo
  "maxAttempts": 8,
  "enabled": true
}
```

- Đăng ký là dữ liệu cấu hình có version + audit; sửa đăng ký chỉ áp
  cho sự kiện sinh sau thời điểm sửa (delivery đã sinh giữ nguyên đích).
- Trần governor: ≤32 đăng ký/loại sự kiện/tenant ở v1 (fan-out ghi);
  vượt trần là lỗi publish/cấu hình rõ, không âm thầm bỏ delivery.
- Filter đánh giá lúc ghi ý định trong giao dịch nguồn — filter lỗi
  biểu thức không được làm hỏng giao dịch nghiệp vụ: validator type-check
  khi lưu đăng ký; lỗi runtime bất ngờ → delivery sinh với cờ
  `filterError` vào DLQ vận hành, giao dịch nguồn vẫn commit. (Đánh đổi
  tuyên bố rõ: mất tự động hoá một lần còn hơn chặn duyệt chứng từ vì
  cấu hình tự động hoá hỏng; DLQ + cảnh báo là lưới.)
- `processSignal`/`startProcess` là người tiêu thụ nội bộ: tín hiệu vào
  quy trình đang chờ đi qua delivery như mọi hiệu ứng sau commit, dedup
  theo `eventId` phía engine adapter.

## 5. Mã lỗi và bề mặt vận hành tối thiểu

| Mã | HTTP | Khi nào |
|---|---|---|
| `EVENT_PAYLOAD_TOO_LARGE` | 422 | Payload khai báo vượt trần governor lúc chạy |
| `CONSUMER_LIMIT_EXCEEDED` | 422 | Vượt trần đăng ký/loại sự kiện |
| `DELIVERY_NOT_FOUND` | 404 | Delivery ngoài tenant/không tồn tại (thống nhất) |
| `REPLAY_FORBIDDEN` | 403 | Replay khi thiếu quyền vận hành tenant |
| `UNKNOWN_NOT_RECONCILABLE` | 409 | Đóng UNKNOWN bằng đối soát tự động khi đích khai không đối soát được |

API vận hành (admin tenant): danh sách delivery theo trạng thái/loại/
bản ghi, chi tiết phong bì (payload đã lọc trường nhạy cảm theo quyền
người xem), replay một delivery/DLQ theo lô có idempotency key, tạm dừng
người tiêu thụ. Console đầy đủ cho UNKNOWN ở `03` §5; UI không lộ tên
công nghệ chiếu/relay.
