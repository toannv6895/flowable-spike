# GĐ1 core generic — checklist thi công + 6 cổng vào đối kháng E1–E6

Ngày 2026-12-23. Nguồn: `gd1-design.md` (architect trưởng) +
`gd1-adversarial.md` (phản biện độc lập, dissent A1–A8) + ADR-0002.
Sáu cổng E1–E6 là **điều kiện đóng GĐ1**, không phải việc làm nếu còn
thời gian. Một bất biến đỏ = chưa đóng. Số đo ghi cấu hình máy/DB/
build, hạt giống cố định, 3 vòng lấy vòng xấu nhất.

## Trạng thái S0 (integrator, đã xong trên cây này)

- [x] Cây `flowable-core-generic` từ `main b6b6c9f` clone bằng deploy
  key trên EC2 (không copy tay cây refactor); diff so refactor ghi
  trong báo cáo S0. Branch đích khi push: `core-generic-gd1`
  (không push main, push cần Toàn duyệt + quét credential).
- [x] Ba module platform `expression`/`recordmodel`/`recordstore`
  sinh bằng `tools/arch/new-module`, index + root pom + app pom +
  Dockerfile + groups.tsv + check-index taxonomy cùng diff; nhóm
  "Dữ liệu, nội dung & truy vấn" 7 → 10 (chạm trigger C4 ở module
  tiếp theo). Ngoại lệ tên `recordmodel`: ADR-0002.
- [x] Hợp đồng `api` tối thiểu đóng băng (stub record/interface/
  exception vocabulary); lát dev chỉ thêm class nội bộ, đổi hợp đồng
  phải qua integrator + cập nhật baseline api-surface.
- [x] Ratchet: TIER map + API-only + api-surface tripwire cho 3 module
  từ lúc sinh; baseline đo exact (modules 41, cross 819, edges 185).
- [x] `contracts/expression/corpus.json` 394 ca từ spike (một nguồn
  sự thật Java+TS) + `docs/expression-spec.md` khung.
- [x] Flyway **V29** `record_core` khung profile postgres (5 bảng +
  migration map + safe-cast + chỉ mục nền + slot promotion).
  Thiết kế gốc gọi V26; main đã dùng V26–V28.
- [ ] `arch-gate` xanh trên EC2 (ratchet + DependencyGraphTest +
  check-index) — chạy khi máy rảnh một heavy job, output vào báo
  cáo đợt. Chưa xanh = S0 chưa đóng cổng kiến trúc.
- [ ] Testcontainers PostgreSQL: integrator thêm
  `org.testcontainers:testcontainers-postgresql` vào bảng
  `tools/arch/import-artifact.tsv` + pom recordstore (test scope)
  **sau khi kiểm chứng package/artifact từ jar thật** trên EC2
  (architect-rules §4: không đoán artifact); lát D không tự thêm.

## Thứ tự lát và điều kiện vào từng lát

Thứ tự merge: S0 → A → C → D → E; B song song A–D, merge trước cổng
đóng; F nghiệm thu từng lát, không chờ cuối. Integrator sở hữu root
pom, `modules/README.md`, baseline ratchet, `tools/arch/*`, Flyway
V29 khung, `contracts/` — không lát nào sửa các file này.

| Lát | Nội dung | Cụm file độc quyền | Cổng vào |
|---|---|---|---|
| A | Expression Java: parser/AST/type-check/evaluator + corpus runner | `modules/platform/expression/**` | E2 probe P2.1 chạy đầu lát, trước đóng băng API |
| B | Expression TS v2 + cờ phiên bản + adapter form | `frontend/src/formspike/**` + phần form chạm expression | Đặc tả/corpus S0; 4 quyết định ngữ nghĩa đã chốt |
| C | Recordmodel: FieldDef, validator, compatibility, definition service + http định nghĩa; mở rộng additive datadictionary FieldDef | `modules/platform/recordmodel/**`, `datadictionary/api/DataDictionaryDefinition.java` | A (api); bảng phân loại thay đổi E5 duyệt trước code |
| D | Recordstore: JDBC, ghi/đọc/truy vấn/aggregate, promotion slot, index job, change log, http bản ghi, stub H2 503 | `modules/platform/recordstore/**`, V29 chi tiết qua integrator | A+C (api); đặc tả promotion E1 + sàn phân quyền E4 duyệt trước code |
| E | Tương thích dataobject + công cụ chuyển đổi/chạy khô + ánh xạ id + cờ cắt chuyển | `modules/platform/dataobject/**` (chỉ adapter + cờ), script migration | D (api); ma trận sở hữu ghi E3 + đếm bẩn E5 xong |
| F | QA đối kháng độc lập: corpus mở rộng + fuzz, benchmark, differential API cũ, race/tenant/dirty-data | Thư mục test riêng + báo cáo; không sửa code sản phẩm | S0; chạy trên từng lát khi xong |

Ba probe rẻ có quyền đổi thiết kế phải chạy **trước** khi xây
recordstore và trước khi chốt lại ước tính: gương Java (P2.1), đếm
bẩn migration (P5.1), kiểm kê consumer API cũ (P3.1). Ước tính
18–26 pw giữ nguyên là chưa có căn cứ (dissent A8): chốt lại sau ba
probe, hoặc cắt phạm vi tường minh (vd hoãn trigram/tìm chuỗi con,
promotion khai báo tay có đối soát), ghi quyết định vào ADR bổ sung.

## E1 — Đặc tả promotion đầy đủ (dissent A2, A1)

Chặn: promotion thành thao tác DBA thủ công; cột slot lệch JSONB im lặng.

- [ ] Chốt một ngưỡng tỉ lệ JSONB/vật lý duy nhất (1,5× gd0-editor-scale
  vs 2× gd0-storage) và ghi lại verdict GĐ0 theo ngưỡng đó (G1.2).
  Chưa chốt = không trích "qua cổng giết" làm căn cứ mở GĐ1.
- [ ] Đặc tả promotion duyệt **trước code recordstore** (G1.1): đặt tên
  slot, trần cột/chỉ mục theo tenant + toàn bảng, vòng đời
  promote/demote, backfill đua ghi (lô 5.000, resumable theo id cursor,
  vacuum sau), đổi kiểu/đổi tên/xoá trường đã promote, ai quyết promote
  (aggregatable/unique tự promotion; còn lại khai báo).
- [ ] Đồng bộ slot ↔ JSONB: đường ghi duy nhất duy trì slot trong cùng
  giao dịch; mọi đường ghi khác (API cũ, import, sửa tay, migration)
  hoặc qua cùng đường hoặc bị chặn tường minh. Đối soát lệch > 0 là
  lỗi cổng, không carry-over (G1.3).
- [ ] Safe-cast chỉ tồn tại kèm quarantine đếm được + báo cáo admin
  tenant; unique trên trường safe-cast còn bản ghi cách ly thì publish
  báo chưa hoàn tất (G1.3).
- [ ] Probe P1.1–P1.6 xanh trên PostgreSQL thật: 50 loại × 5 indexed,
  10 loại nóng promote; ghi qua từng đường + đối soát; backfill 500k
  đua 10 client ghi; bẩn + unique; đổi định nghĩa trường nóng; giết
  tiến trình giữa CREATE INDEX CONCURRENTLY (INVALID index xử lý
  không cần DBA tay).
- Điều kiện thu hẹp: P1.1 cho thấy slot làm loại không liên quan chậm
  rõ ở 50 loại → quay lại D2 cân nhắc bảng vật lý cho loại nóng trước GĐ2.

## E2 — Gương Java + fuzz trước khi đóng băng API biểu thức (A3)

Chặn: hai bộ máy lệch nhau phát hiện sau khi form đã lưu biểu thức.

- [ ] Toàn chốt 4 đổi hành vi (null lan truyền, round HALF_UP xa 0,
  `'1' == 1` false, `'10' > '2'` false) + thứ tự sắp xếp tiếng Việt
  duy nhất, trước migration biểu thức cũ (G2.1).
- [ ] P2.1: evaluator Java BigDecimal chạy corpus 394/394 (hoặc đặc tả
  sửa + corpus cập nhật có lý do) là điều kiện đóng băng cú pháp/ngữ
  nghĩa; trước đó không publish định nghĩa chứa biểu thức tổng hợp mới
  vào dữ liệu dùng thật.
- [ ] P2.2 fuzz differential TS↔Java ≥10.000 ca hạt giống cố định vào
  CI/cổng đợt, so cả mã lỗi + vị trí; ca lệch tối thiểu hoá vào corpus.
- [ ] P2.3 đường thật: corpus qua HTTP + JSON + JSONB + đọc lại + tính
  lại server; decimal dạng chuỗi và number cũ; scale `1.00`, `1e2`,
  số nguyên >2^53; đầu vào number mất chính xác bị phát hiện/cảnh báo.
- [ ] G2.3: danh sách trắng SQL pushdown có corpus con trên PostgreSQL
  thật, hoặc tuyên bố tường minh GĐ1 không dịch biểu thức xuống SQL
  (thiết kế hiện tại: không dịch tổng quát). Không trạng thái lửng.
- [ ] P2.6/G2.4: trích biểu thức form/page thật (gồm qf85ii) parse +
  type-check + chạy lại ngữ nghĩa mới; báo cáo tỉ lệ parse/type-check/
  đổi kết quả; hạn chót + tiêu chí hết legacy không-kiểu; số biểu thức
  legacy còn sống là chỉ số đóng cổng.
- [ ] Corpus mở rộng ≥500 ca (enum, reference một cấp có dữ liệu,
  $record/$input/$currentUser/$now, múi giờ lạ, avg âm lớn, collation
  tiếng Việt); Java và TS cùng 100%, lệch 0.

## E3 — Sở hữu ghi API cũ/mới + tiêu chí tắt API cũ (A4)

Chặn: dual-write trá hình, dữ liệu phân kỳ, API song song thành vĩnh viễn.

- [ ] P3.1 kiểm kê consumer ba API cũ + `dataObjectTask` (code + telemetry
  đếm gọi theo endpoint/consumer từ GĐ1), phân loại nội bộ/template/
  script. Không có danh sách = không tuyên bố tắt được.
- [ ] G3.1 ma trận sở hữu ghi theo (tenant, loại): ai là nguồn sự thật,
  phía còn lại đọc-only hay bị chặn ghi tường minh; duyệt **trước code
  API mới** (lát D/E). Dual-write cấm phải ép bằng kiến trúc/test.
  Dual-read một chu kỳ, cắt chuyển theo tenant, rollback trỏ bảng cũ.
- [ ] G3.2 đóng băng tính năng API cũ từ GĐ1 (chỉ sửa lỗi bảo mật/mất
  dữ liệu); tiêu chí tắt viết trước: consumer nội bộ = 0, lượng gọi
  ngoài dưới ngưỡng X trong Y chu kỳ, ai quyết. Thiếu tiêu chí thì ghi
  thẳng API cũ sống vô hạn + cộng chi phí duy trì vào mọi giai đoạn sau.
- [ ] P3.2 bảng phân kỳ ngữ nghĩa cũ/mới có chủ đích (null, so sánh,
  computed, lọc, sắp xếp, phân trang, lỗi) là tài liệu sản phẩm;
  P3.3 ghi chéo hai phía nhất quán hoặc bị chặn rõ. Phân kỳ ngoài bảng
  đã duyệt = lỗi cổng (G3.3).
- [ ] P3.4 diễn tập cắt chuyển + lùi một tenant mẫu (đếm + checksum +
  dual-read + rollback), đo cửa sổ bảo trì, dữ liệu ghi trong lúc cắt
  chuyển đi đâu.

## E4 — Sàn phân quyền tối thiểu ngay GĐ1 (A5) — rủi ro chặn tuyệt đối

Chặn: rò dữ liệu qua aggregate/reference/lọc-oracle/unique-oracle
trước GĐ5; rò rồi không sửa ngược được.

- [ ] G4.1 sàn bắt buộc: fail-closed tenant + loại mặc định
  (allowedGroups rỗng = chỉ admin tenant, áp ngay API mới); mọi truy
  vấn qua một cổng predicate duy nhất biên dịch từ ActorContext +
  định nghĩa; reference/aggregate không vượt quyền loại đích; 404
  thống nhất ngoài quyền/không tồn tại; unique thông điệp trung tính;
  đọc định nghĩa cũng theo quyền loại.
- [ ] Principal rỗng/dev-header giả lập → 403, không thành hệ thống;
  kiểm cả đường adapter API cũ (P4.3). Core mới không xây trên
  "unset = system bypass" của CurrentUserContext.
- [ ] P4.1 ma trận rò actor × thao tác × bề mặt (đọc, danh sách, count,
  lọc/sắp xếp từng trường, aggregate dòng con, reference một cấp, tìm
  chuỗi con, tạo trùng unique, đọc định nghĩa) + P4.2 oracle nhị phân
  suy giá trị trường nhạy cảm bằng lọc `> X` + count.
- [ ] G4.2 tuyên bố vận hành tường minh: dữ liệu thật có vào hệ thống
  trước GĐ5 hay không, ai chịu, ép bằng cơ chế gì (môi trường/tenant
  mẫu). Có dữ liệu thật trước GĐ5 mà không có sàn G4.1 = **không mở**.
- [ ] P4.4 predicate hàng mẫu (chi nhánh của tôi) chèn vào cổng truy
  vấn, đo lại p95 + plan trong cổng E6, để GĐ5 không chọn giữa phân
  quyền và p95.
- [ ] Trường `sensitive` trong FieldDef lưu từ GĐ1 (chưa ép đầy đủ);
  lọc/sắp xếp/aggregate trên trường nhạy cảm theo đúng sàn trên,
  không hứa tính năng GĐ5 phải rút lại.

## E5 — Migration khô trên dữ liệu thật + corpus bẩn (A6)

Chặn: một bản ghi bẩn chặn chỉ mục/publish, hoặc safe-cast thành NULL
và biến mất khỏi tổng.

- [ ] P5.1 đếm bẩn trên bản sao toàn bộ định nghĩa/instance hiện có
  (gồm qf85ii 25 model): sai kiểu, thiếu bắt buộc, trùng business_key,
  reference hỏng, số dạng chuỗi, ngày sai, enum lạ, trường lạ — số
  lượng + ví dụ. Đầu vào chốt lại ước tính migration (G5.1).
- [ ] P5.2 corpus bẩn tổng hợp hạt giống cố định; migration khô báo
  đúng từng bản ghi theo lớp lỗi, không ép kiểu im lặng, không dừng
  ở lỗi đầu tiên; quarantine đếm được là tính năng, không phải script
  chạy một lần.
- [ ] P5.3/G5.2 bảng phân loại thay đổi định nghĩa × có dữ liệu × kết
  quả (cho phép/chặn/cần chuyển đổi khai báo) duyệt trước code
  recordmodel; thay đổi ngoài bảng chặn publish mặc định. Gồm thêm
  unique lên dữ liệu trùng, reference hỏng, đổi computed.
- [ ] G5.3 chuẩn hoá canonical (thứ tự khoá, scale số, null vs thiếu)
  viết trước; checksum tính trên dữ liệu gốc đối chiếu đích theo quy
  tắc đó; mọi giá trị bị biến đổi có dòng báo cáo, thiếu = lỗi cổng.
- [ ] P5.4 lịch sử không đổi: instance version cũ mở lại sau khi định
  nghĩa lên version mới (đổi computed, thêm/xoá trường) cho giá trị
  lịch sử đúng ngữ nghĩa đã chốt, có oracle tính tay.
- [ ] P5.5 cắt chuyển + ghi sau cắt chuyển rồi lùi: mất mát = 0 hoặc
  tuyên bố tường minh cửa sổ mất mát được chấp nhận.

## E6 — Cổng hiệu năng đầu-cuối qua API (A7)

Chặn: p95 SQL cache nóng xanh trivially trong khi API thật chậm vì
N+1/serialize/count/predicate.

- [ ] G6.1 cổng thay bằng đầu-cuối qua HTTP API thật (xác thực + sàn
  phân quyền E4 + định nghĩa + count + trang + reference + computed)
  ở pilot 100k và benchmark 1M (+500k dòng con, tenant lệch 90%),
  lạnh + ấm cache, máy pilot 4 vCPU/16 GiB cạnh máy benchmark
  8 vCPU/32 GiB, 3 vòng lấy xấu nhất. Ngưỡng: danh sách lọc+sắp xếp+
  trang 50 p95 < 300 ms; count pager p95 < 300 ms; aggregate promoted
  p95 < 1 s ở 100k và ≤2× tham chiếu vật lý ở 1M (đo lại slot dùng
  chung; trượt → quay lại D2 với số đo trước GĐ2).
- [ ] P6.2 bộ hình dạng truy vấn viết trước: lọc tổ hợp lệch thứ tự
  composite, sắp xếp trường không indexed (từ chối rõ), lọc reference,
  tìm chuỗi con tiếng Việt có/không dấu qua trigram, trang sâu +
  keyset, count có predicate, aggregate tháng×nhóm, chi tiết 200
  dòng con + computed. Mỗi hình dạng ngưỡng riêng hoặc ngoài ngân
  sách tường minh.
- [ ] P6.3/G6.2 khẳng định plan EXPLAIN trong CI từng hình dạng cổng:
  đúng chỉ mục, không seqscan bảng chung, vị từ khớp partial index
  (bẫy Q2a). Plan đổi = lỗi CI.
- [ ] P6.4 đọc+ghi đồng thời (20 đọc/giây + burst ghi 10/giây) trong
  lúc backfill/đổi định nghĩa chạy nền; nhiều tenant cùng nóng; bloat
  sau xoá mềm hàng loạt + vacuum.
- [ ] P6.5/G6.3 ngân sách chỉ mục ép được: khai indexed/searchable/
  promotion vượt trần bị từ chối/cảnh báo có số chi phí ghi ước tính;
  đo ghi ở 0/5/10 chỉ mục biểu thức + GIN + promotion để neo trần.
- [ ] G6.4 aggregate 1M máy pilot + cache lạnh có số riêng; vượt 1 s
  thì tuyên bố pilot không gồm aggregate thời gian thực ở quy mô đó,
  hoặc promotion thành mặc định cho aggregatable — quyết trước GĐ3.

## Cổng nghiệm thu còn lại (gd1-design §8)

- [ ] Ghi đồng thời: hai PUT cùng rowVersion đúng một qua một 409;
  trùng business_key 50 luồng đúng một thành công; trùng id client
  cùng payload replay/khác payload 409; ghi dòng con đồng thời không
  mất computed cha; xoá đích reference đua tạo reference không treo.
- [ ] Tương thích cũ: qf85ii qua API cũ không đổi hành vi (differential
  565 endpoint nền, cập nhật nền tại S0 trên b6b6c9f; chạy khi merge C
  chạm datadictionary và E chạm dataobject); form v1 kết quả cũ nguyên
  trạng; chuyển đổi một tenant mẫu checksum 100% + rollback drill.
- [ ] Định nghĩa: publish đóng băng; breaking khi có instance bị từ
  chối kèm danh sách; instance version cũ đọc đúng default/ẩn trường
  bỏ; sửa status qua CRUD bị từ chối.
- [ ] Kiến trúc: arch-gate xanh; không cạnh ngoài DAG ADR-0002; app
  boot H2 nguyên trạng (records 503 rõ) và boot postgres migrate từ
  DB trống + DB có dữ liệu V28; quét credential trước mọi push.

## Điều kiện dừng/thu hẹp GĐ1

Ngoài điều kiện p95 wedge: gương Java lệch không sửa được bằng đặc
tả; migration bẩn vượt ngưỡng xử lý tự động; promotion 50 loại làm
bảng chung suy biến (P1.1); sàn phân quyền không ép được mà không kéo
GĐ5 lên. Phương án thu hẹp viết sẵn: "biểu thức hai phía + tổng hợp
dòng con trên API cũ" đóng gap tổng tiền qf85ii, hoãn recordstore mới.

Ngoài cổng GĐ1 (không tuyên bố): hành động nhiều bước/idempotency
execution (GĐ2), biến động/rollup (GĐ3), outbox relay/Quickwit (GĐ4;
GĐ1 chỉ giữ projectable + change log + seq), phân quyền hàng/trường
đầy đủ (GĐ5), builder UI (GĐ6). Wedge/người thiết kế thật D8 là cổng
mở GĐ2, không chặn GĐ1.
