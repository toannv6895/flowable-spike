# GĐ1 core generic — decision chờ duyệt (gate3)

Ngày 2026-12-24. Trạng thái: **CHỜ DUYỆT** — chưa đóng băng đặc tả,
chưa migration biểu thức/dữ liệu cũ theo các khuyến nghị dưới đây cho
tới khi được chốt. Corpus/Java/TS hiện đã giả định các khuyến nghị
này (gate2), nên chốt khác điểm nào thì sửa corpus/spec cùng diff và
chạy lại fuzz TS↔Java trước khi tuyên bố đóng E2.

## D1. Ngữ nghĩa biểu thức v2 (khuyến nghị spike, gate2)

| # | Quyết định | Khuyến nghị | Hệ quả nếu đổi |
|---|---|---|---|
| 1 | Null lan truyền | Số học/hàm với null → null, Kleene ba trị, thay null→0 của v1 | Tổng tiền thiếu dòng con đổi kết quả; form v1 giữ evaluator v1 qua cờ phiên bản |
| 2 | Round | `round(-2.5) = -3`, HALF_UP xa 0 | Lệch tiền ở ca biên âm |
| 3 | Bằng nhau khác kiểu | `'1' == 1` false, kiểu chặt không ép ngầm | Biểu thức legacy dựa ép kiểu sẽ đổi kết quả, công cụ validate phải liệt kê |
| 4 | So sánh chuỗi số | `'10' > '2'` false (chuỗi), thứ tự code point NFC trong biểu thức | Sắp xếp/lọc biểu thức khác sắp xếp danh sách (D1.5) |
| 5 | Sắp xếp danh sách tiếng Việt | Một thứ tự duy nhất người dùng thấy: collation tiếng Việt ở tầng danh sách (SQL), biểu thức giữ code point | Cần probe P2.5 trên PostgreSQL thật (collation khả dụng theo image DB) trước khi hứa |

12 ambiguity (`qa/gd1/ambiguity_probes.json`), khuyến nghị gate2 giữ
nguyên: amb-001/002 lỗi kiểu; amb-003/004 false không lỗi;
amb-005/006 null thắng; amb-007/008 short-circuit bỏ kiểm kiểu nhánh
chết ở runtime, type-checker vẫn bắt lỗi tĩnh; amb-009 coalesce
**không** nuốt lỗi (ngược spike, che lỗi dữ liệu là nguy hiểm);
amb-010 biến lạ trong coalesce là lỗi unknown-field; amb-011 điều
kiện `?:` không bool/null là lỗi kiểu, không truthy; amb-012 hàm sai
kiểu đối số là `EXPRESSION_TYPE_ERROR`.

## D2. Telemetry + tiêu chí tắt API cũ (đề xuất, kế thừa devE §4)

Hiện trạng đo được: telemetry đã có ở lớp service dataobject
(`LegacyApiTelemetry`, đếm tenant/thao tác/consumer/chủ ghi/kết quả +
systemActorCalls), kiểm kê tĩnh gate3 trong `gd1-gate3.md`. Giới hạn
thật: bộ đếm trong bộ nhớ (mất khi restart, không có endpoint đọc),
chỉ phủ dataobject — dictionary/master-data chưa có telemetry, và
chưa có số gọi chạy thật nào. Chưa tuyên bố tắt được.

Đề xuất chốt:

1. Đóng băng tính năng API cũ từ GĐ1: chỉ sửa lỗi bảo mật/mất dữ
   liệu; tính năng mới chỉ vào record core.
2. Bền hoá telemetry trước pilot: flush định kỳ ra bảng/log có cấu
   trúc theo ngày (tenant, thao tác, consumer, chủ ghi, kết quả),
   giữ tối thiểu 90 ngày; mở rộng phủ dictionary + master-data cùng
   cơ chế; endpoint/admin đọc chỉ cho admin tenant.
3. Tắt theo từng (tenant, definition), không tắt toàn cục một lần,
   khi đồng thời: (a) consumer nội bộ form/design/engine-task = 0
   trong 2 chu kỳ phát hành liên tiếp; (b) lượng gọi `rest` còn lại
   < 0,1% tổng lời gọi record API của tenant trong 30 ngày;
   (c) definition ở trạng thái RECORD ít nhất 1 chu kỳ và verify
   checksum sạch; (d) người quyết: Toàn, trên báo cáo telemetry.
4. Thiếu chốt ngưỡng/người quyết/bền hoá thì ghi thẳng: API cũ sống
   vô hạn, chi phí duy trì adapter + telemetry cộng vào mọi giai
   đoạn sau (không giấu trong ước tính GĐ2+).

## D3. Row-predicate sàn tối thiểu (P4.4) — cần policy trước code

Hiện trạng: sàn GĐ1 là tenant + allowedGroups mức loại, fail-closed,
principal rỗng 403 (http_probe E4 PASS gate1/gate2). Chưa có policy
hàng: `ActorContext` chỉ có tenant/user/groups/source,
`RecordTypeDefinition` chỉ có allowedGroups — không có trường nào
khai "actor chỉ thấy branch của mình", và group `branch-hn` trong
bench cũ chỉ là nhãn, không được ép ở đâu (hình dạng bench đó đo
danh sách không lọc, đã ghi BLOCKED). Tự chế quy ước group→giá trị
trường trong code sản phẩm là quyết định ngữ nghĩa bảo mật chưa
được duyệt, không làm ở gate3.

Khuyến nghị sàn tối thiểu cho GĐ2/GĐ5 cắm vào, cần chốt một trong:

- **A (khuyến nghị):** khai báo trên định nghĩa: `rowScopeField` +
  ánh xạ group→giá trị cho phép (vd group `branch-hn` → branch=HN),
  store biên dịch predicate vào mọi đường đọc/ghi/count/aggregate/
  reference tại một cổng duy nhất, admin tenant bỏ qua tường minh,
  ngoài phạm vi = 404 thống nhất. Chi phí hình dạng đã đo mẫu ở
  gate3 (predicate AND trên slot) để GĐ5 không chọn giữa phân quyền
  và p95.
- **B:** hoãn toàn bộ tới GĐ5 như kế hoạch gốc, với tuyên bố vận
  hành tường minh: dữ liệu thật nhiều chi nhánh không vào hệ thống
  trước GĐ5, hoặc mọi người trong tenant thấy mọi hàng là chấp nhận
  được theo tenant mẫu. Không có tuyên bố này thì không mở dữ liệu
  thật (checklist G4.2).

## D4. Tương thích cũ còn mở (devE §7, nhắc lại để chốt một lần)

1. `__legacy_open__` cho allowedGroups rỗng khi cắt chuyển: giữ
   hành vi API cũ (khuyến nghị) hay fail-closed và gãy người dùng
   hiện tại của definition mở?
2. Principal vắng mặt qua actor hệ thống có tên `dataobject-internal`
   (giữ `dataObjectTask`, đếm telemetry riêng — khuyến nghị) hay
   siết 403 và sửa engine gắn principal tường minh trước cắt chuyển?
3. Ba khoảng trống hợp đồng: update command không mang
   business/external key; fence ghi API mới trong MIGRATING/
   ROLLING_BACK/sau rollback chưa ép bằng kiến trúc; trường tên hệ
   thống (`id`) trong định nghĩa chuyển đổi. Khuyến nghị: sửa hợp
   đồng qua integrator trước pilot thật, ghi nhận là giới hạn GĐ1
   chỉ khi chưa có tenant thật cắt chuyển.

## Điều kiện đóng sau khi duyệt

Chốt D1 → corpus/spec cùng diff + fuzz lại + probe collation P2.5.
Chốt D2 → bền hoá telemetry + phủ dictionary/master-data.
Chốt D3-A → triển khai predicate + ma trận rò P4.1/P4.2 mở rộng hàng.
Chốt D3-B → tuyên bố vận hành vào tài liệu pilot.
Chưa chốt thì verdict GĐ1 giữ PARTIAL dù các cổng đo được đã PASS.
