# GĐ1 core generic — QA F độc lập: oracle/probe cổng nghiệm thu + kết quả trên khung S0

Ngày 2026-12-23, lát F (QA đối kháng độc lập). Nguồn: `gd1-design.md`,
`gd1-adversarial.md` (dissent A1–A8, probe P1.1–P6.5), `gd1-checklist.md`
(6 cổng đóng E1–E6), ADR-0002. Bộ probe ở `qa/gd1/` (thư mục test riêng,
không sửa code sản phẩm, không sửa `contracts/`/`tools/arch/`/baseline —
integrator sở hữu). Kịch bản đầy đủ: `qa/gd1/scenarios.md`.

## 0. Trạng thái trước (đọc phần này là đủ để quyết)

**Sẵn sàng nghiệm thu từng lát: CÓ, với điều kiện chạy trên EC2.**
Mọi cổng E1–E6 đã có oracle + probe/kịch bản chạy được khi lát dev
tuyên bố xong (§2–§3). Phần chạy được ngay trên khung S0 đã chạy (§4).

**Chưa đóng được cổng nào ở thời điểm báo cáo** — đúng kỳ vọng: lát
A/C/D đang thi công song song trên cùng cây (ảnh chụp 23:02 ICT:
expression 24 file main/4 test, recordmodel 30/0, recordstore 29/3;
corpus hợp đồng đã mở 394 → 561 ca; spec 64 → 184 dòng), lát B
(`expression.ts` vẫn 662 dòng v1) và E chưa thấy. QA F không tuyên bố
PASS cho tính năng chưa xong; BLOCKED ghi tách riêng, không phải PASS.

**Môi trường local chặn phần nặng:** máy này không có Java/Maven/psql/
Docker, RAM trống ~0,6 GiB — arch-gate đầy đủ, HTTP probe, benchmark
1M, EXPLAIN, rollback drill đều BLOCKED tại local, chạy trên EC2 một
heavy job theo checklist (lệnh chính xác §3). Đây là blocked lớp môi
trường, không phải blocked thiết kế probe.

**Phát hiện cần xử lý trước khi đóng băng/merge (§5):**

1. `check-index` PASS lúc bắt đầu (218 cạnh Maven) → **FAIL drift**
   cuối buổi (223 cạnh): lát dev thêm dependency nhưng đoạn
   generated:deps chưa sinh lại. Integrator chạy
   `tools/arch/check-index --write` + review diff; arch-gate chưa xanh
   thì S0 chưa đóng cổng kiến trúc (checklist còn mở mục này).
2. **12 ca ngữ nghĩa biểu thức chưa chốt** (`qa/gd1/ambiguity_probes.json`):
   so sánh thứ tự khác kiểu, bằng nhau với bool, null thắng lỗi kiểu
   hay ngược lại, short-circuit bỏ kiểm kiểu, coalesce nuốt lỗi.
   Bắt từ fuzz vòng đầu lệch 282/10.000 oracle-vs-spike. Chưa chốt =
   chưa đóng băng đặc tả E2; bốn quyết định đổi hành vi + thứ tự sắp
   xếp tiếng Việt vẫn chờ Toàn (expression-spec).
3. Corpus hợp đồng đổi SHA so với S0 (394 ca
   `753b53b8…` → 561 ca `4737bba7…`) kèm spec mở rộng cùng buổi —
   hợp lệ theo luật contracts nếu diff spec/corpus đi cùng nhau khi
   merge; integrator xác nhận tại merge, QA không tự sửa contracts.
4. DTO http không nằm trong hợp đồng `api` đóng băng S0 (recordstore
   http xuất hiện trong lúc thi công, route khớp design §5.1). Probe
   đã khớp theo route/DTO thật; lát C (definitions http) cần đóng
   băng hình dạng tương tự để probe chạy không sửa.

## 1. Oracle cổng nghiệm thu (một bất biến đỏ = chưa đóng)

| Cổng | Oracle đóng cổng | Probe/kịch bản |
|---|---|---|
| E1 promotion | P1.1–P1.6 xanh trên PG thật; đối soát slot↔JSONB lệch 0; dirty/quarantine đếm đúng manifest; INVALID index hồi phục không DBA tay; trần slot/index chặn publish nêu số | `scenarios.md` E1, `explain_check.py`, `dirty_corpus.py` |
| E2 biểu thức | Corpus ≥500 Java+TS 100% gồm error code; fuzz ≥10.000 lệch 0; đường thật HTTP/JSON/JSONB không đổi kết quả; SQL pushdown trắng hoặc tuyên bố không dịch; biểu thức thật qf85ii báo parse/type-check/đổi kết quả | `corpus_check/expand.py`, `fuzz_gen/compare.py`, `js_corpus_runner.mjs`, `ambiguity_probes.json` |
| E3 API song song | Ma trận sở hữu ghi (tenant, loại) ép bằng test; ghi chéo nhất quán hoặc chặn tường minh; phân kỳ ngoài bảng §5 = lỗi; kiểm kê consumer + telemetry; tiêu chí tắt API cũ viết trước | `consumer_inventory.py`, `differential_qf85ii.py`, `scenarios.md` E3 |
| E4 sàn phân quyền | Ma trận rò P4.1 không ô nào phân biệt dữ liệu ngoài quyền; oracle nhị phân P4.2 không suy được giá trị nhạy cảm; principal rỗng 403 mọi đường gồm adapter cũ; predicate hàng mẫu đo p95 trong E6 | `http_probe.py --only tenant`, `bench_list.py` hình dạng predicate |
| E5 migration | Đếm bẩn P5.1 + corpus bẩn P5.2 báo đúng từng bản ghi; bảng phân loại thay đổi duyệt trước code; checksum chuẩn hoá + báo cáo biến đổi; lịch sử version cũ đúng oracle tay; rollback mất mát 0 | `dirty_corpus.py`, `checksum.py`, `differential_qf85ii.py`, drill `scenarios.md` |
| E6 hiệu năng | p95 đầu-cuối HTTP: danh sách/count < 300 ms, aggregate promoted < 1 s @100k và ≤2× vật lý @1M; 3 vòng xấu nhất, lạnh+ấm, pilot+benchmark; plan CI không seqscan/thiếu vị từ partial; ngân sách chỉ mục ép được | `seed_1m.sql`, `bench_list.py`, `explain_check.py` |
| Còn lại §8 | Race rowVersion/business_key/clientId đúng một thắng; qf85ii differential không đổi hành vi API cũ; publish đóng băng/breaking; arch-gate xanh; boot H2 503 + PG migrate trống/V28; quét credential trước push | `http_probe.py`, `arch_gate_qa.sh`, `differential_qf85ii.py http` |

Quy tắc verdict: PASS/FAIL/BLOCKED tách riêng; route chưa có = BLOCKED,
dev tuyên bố xong thì `--expect-ready` biến BLOCKED thành FAIL. Số đo
ghi cấu hình máy/DB/build, hạt giống cố định, 3 vòng lấy xấu nhất.

## 2. Bộ probe đã dựng (`qa/gd1/`, 16 file + results/)

| File | Việc | Chạy khi |
|---|---|---|
| `corpus_check.py` | Toàn vẹn corpus hợp đồng, hạng mục, khoảng trống ≥500, error code | ngay |
| `corpus_expand.py` + `corpus_expansion.json` | 135 ca mở rộng độc lập (enum 20, reference 25, context 25, timezone 30, aggregate-large 15, collation-vi 20), oracle Python Decimal/NFC/zoneinfo | ngay |
| `fuzz_gen.py` / `fuzz_compare.py` | Fuzz có kiểu hạt giống 20261223 + oracle thứ ba; đối chiếu hai phía gồm mã lỗi | ngay (JS) / dev xong (Java+TS) |
| `js_corpus_runner.mjs` | Runner corpus/fuzz cho evaluator JS (adapter spike/formspike) | ngay / lát B |
| `ambiguity_probes.json` | 12 ca đặc tả chưa chốt chờ architect/Toàn | quyết định |
| `http_probe.py` | Computed, race 50 luồng, tenant/actor/unique-oracle, query, definition, reference block, history qua `/api/records/**` | stack thật |
| `seed_1m.sql` + `bench_list.py` | Seed 1M + 500k con, tenant lệch 90%; p95 đầu-cuối 9 hình dạng P6.2 + predicate P4.4 + mixed-load P6.4 | EC2 PG thật |
| `explain_check.py` | Plan CI P6.3, đối soát slot P1.2, dirty safe-cast, INVALID index P1.6 | EC2 PG thật |
| `differential_qf85ii.py` | Static: kiểm kê fixture + trích biểu thức + đếm bẩn; http: diff hai phía chuẩn hoá volatile | ngay / hai stack |
| `dirty_corpus.py` | Corpus bẩn 21 dòng/17 bẩn/9 lớp + manifest; `--check` đối chiếu endpoint chạy khô | ngay / lát E |
| `consumer_inventory.py` | P3.1 kiểm kê tĩnh consumer API cũ + dataObjectTask | ngay |
| `checksum.py` | Checksum chuẩn hoá G5.3 (sort key, NFC, decimal chuẩn, null≠thiếu) | drill |
| `arch_gate_qa.sh` | check-index + DAG ADR-0002 + V29 + cấm cast trực tiếp + quét credential; `--static` không cần Java | ngay / EC2 đầy đủ |
| `scenarios.md` | Kịch bản P1.1–P6.5 + rollback drill 6 bước | nghiệm thu từng lát |

## 3. Lệnh chạy khi dev xong (EC2, một heavy job)

```bash
cd qa/gd1
./arch_gate_qa.sh                                    # arch-gate đầy đủ
QA_BASE_URL=http://localhost:8080 python3 http_probe.py --expect-ready
psql "$DATABASE_URL" -f seed_1m.sql                  # sau publish qa_bench_*
QA_BASE_URL=... python3 bench_list.py --rounds 3 --samples 100 \
  --label benchmark-8vcpu-warm --physical-agg-ms <tham chiếu vật lý cùng máy>
QA_PSQL="psql $DATABASE_URL -At" python3 explain_check.py
QA_DRYRUN_URL=... python3 dirty_corpus.py --check
QA_BASE_OLD=... QA_BASE_NEW=... python3 differential_qf85ii.py http requests.jsonl
# fuzz hai phía: runner Java (lát A) + runner TS v2 (lát B) -> fuzz_compare.py
```

Thứ tự nghiệm thu theo lát: A → P2.1 corpus Java + ambiguity chốt;
B → fuzz differential + P2.6; C → bảng phân loại P5.3 + definition
probe; D → http_probe + P1/P4/P6; E → P3.3/P5.2/P5.5 + differential
qf85ii + rollback drill. F không chờ cuối.

## 4. Kết quả chạy được ngay trên khung S0 (2026-12-23 tối ICT)

### Đã chạy — PASS

- **Corpus hợp đồng toàn vẹn:** 394 ca lúc bắt đầu (SHA khớp S0
  `753b53b8…`, decimal 92/aggregate 90/string 50/compare 42/null 38/
  round 31/date 27/error 24, không trùng id, decimal dạng chuỗi) →
  561 ca cuối buổi do lát A mở rộng (thêm enum/reference/context/
  timezone/collation/semantics/typecheck, error có code). Corpus QA
  mở rộng 135 ca riêng; tổng đối chiếu 696 ca. Gap còn: SHA đổi cần
  integrator xác nhận spec đi cùng diff (§0.3).
- **Fuzz oracle kiểm chứng:** generator có kiểu 10.000 ca hạt giống
  20261223, oracle Python vs spike `custom.mjs` **lệch 0**. Corpus mở
  rộng 135 ca vs spike **lệch 0**. (Spike là prototype v2 GĐ0, không
  phải TS lát B — chứng minh oracle/probe đúng, chưa chứng minh hai
  phía sản phẩm khớp.)
- **check-index lúc S0:** PASS (42 entry, 41 module, 218 cạnh).
  DAG ba module đúng ADR-0002 (expression ∅; recordmodel →
  datadictionary+expression; recordstore → expression+kernel+
  recordmodel cuối buổi). V29 đủ 6 bảng, 12 slot, 4 safe-cast.
  Quét credential `qa/gd1/` sạch. Không cast trực tiếp trong recordstore.
- **qf85ii static:** 13 file fixture, 21 model đếm được từ fixture
  (1 dictionary + 9 data object + 2 master data + 4 form + 5 page;
  báo cáo gốc 25 gồm workspace/app ngoài fixture), 3 biểu thức computed
  `quantity * unitPrice`, dữ liệu mẫu 18 dòng, bẩn tĩnh 0 theo định
  nghĩa dictionary. Gap tổng tiền nằm ở computed dòng con — đúng
  oracle `sum(lines.amount)` của http_probe.
- **Corpus bẩn:** sinh 21 dòng, 17 bẩn, 9 lớp (wrong_type 4,
  missing_required 4, duplicate_unique 2, broken_reference 2,
  number_not_string 2, bad_date 2, unknown_enum 2, unknown_field 1,
  float_artifact 1) + manifest kỳ vọng cho lát E.
- **Kiểm kê consumer tĩnh P3.1:** api data-objects 4 file,
  data-dictionary 4, master-data 7, dataObjectTask 4,
  DataObject*Service 14, MasterDataService 9, DataDictionaryService 9
  (backend/frontend/test). Telemetry lượng gọi: lát E đã có
  LegacyApiTelemetry trong cây cuối buổi — chưa đo số gọi thật.

### Đã chạy — phát hiện (không phải PASS)

- **Fuzz vòng đầu (không kiểu) lệch 282/10.000** oracle-vs-spike,
  phân loại thành 12 ca ambiguity (§0.2). Oracle QA cũng tự bắt lỗi
  của chính nó (null==null trong eq-mixed, len đếm tay, $now thiếu
  `$ts`) và đã sửa — ghi rõ để không đọc thành lỗi engine.
- **Corpus 561 ca vs spike:** lệch giá trị 21/546 (ngoài mã lỗi):
  enum thứ tự/nối chuỗi, reference trần, `$currentUser.id`, `$now`,
  contains NFC, count/min/max phi số, round âm, `date()`, min ngày,
  `a.constructor`, len thừa đối số, addDays thập phân. Đúng kỳ vọng:
  corpus mới mã hoá ngữ nghĩa sản phẩm vượt prototype spike; hai phía
  sản phẩm phải đạt 100%, spike không phải oracle đóng cổng.
- **check-index FAIL drift cuối buổi** (223 cạnh, §0.1).

### BLOCKED — chưa chạy được, lý do lớp rõ

| Hạng mục | Lớp blocked | Mở bằng |
|---|---|---|
| arch-gate đầy đủ (ratchet/DependencyGraphTest) | local không Java/Maven | EC2 một heavy job |
| http_probe / bench 1M / EXPLAIN / rollback drill | không stack/PostgreSQL local; lát C/D/E chưa tuyên bố xong | EC2 + dev xong từng lát |
| Fuzz Java↔TS sản phẩm | Java chưa tuyên bố xong, TS v2 chưa có (v1 662 dòng, không node_modules local) | lát A+B xong |
| Differential qf85ii http, dirty --check | chưa có hai stack/endpoint chạy khô | lát E xong |
| P1.1–P1.6, P4.2, P6.4 bloat | cần PG thật + dữ liệu quy mô | EC2 theo scenarios.md |

Probe tự kiểm chứng hành vi BLOCKED đúng thiết kế: http_probe không
server → BLOCKED thoát 2; explain thiếu psql → BLOCKED thoát 2;
bench không server → mọi hình dạng BLOCKED, không xanh giả.

## 5. Bảng phân kỳ API cũ/mới có chủ đích (P3.2, tài liệu sản phẩm)

Phân kỳ ngoài bảng này khi differential chạy = lỗi cổng G3.3.

| Mặt | API cũ | API mới | Nguồn |
|---|---|---|---|
| Decimal | number JSON | chuỗi JSON chính xác | design §5.1 |
| Null biểu thức | null→0 (v1) | null lan truyền (v2, chờ chốt) | spec khung |
| So sánh | lỏng (`'1'==1` true) | kiểu chặt (false, chờ chốt) | spec khung |
| Round | −2,5 → −2 | HALF_UP xa 0 → −3 (chờ chốt) | spec khung |
| Computed | browser | server tính lại, client gửi bị bỏ qua | design §3.3 |
| Lọc/sắp xếp | bộ nhớ | đẩy DB, ngoài allowlist 400, sắp xếp không indexed từ chối | design §4.1 |
| Xoá | cứng/không mềm | xoá mềm + restore, reference onDelete | design §3.4 |
| Unique | không thật | unique một phần + thông điệp trung tính | design §3.2/E4 |
| Quyền loại | allowedGroups cũ | rỗng = chỉ admin tenant (fail-closed loại mới) | E4 |
| Lỗi ngoài quyền | phân biệt được | 404 thống nhất, principal rỗng 403 | E4 |
| Phân trang | offset | keyset cursor mặc định, offset trần 10.000 | design §4.1 |
| Status | sửa qua CRUD | cột hệ thống, CRUD sửa bị từ chối | design §2 |

## 6. Quyết định/đầu vào còn thiếu để đóng GĐ1

1. Toàn chốt 4 đổi hành vi biểu thức + thứ tự sắp xếp tiếng Việt +
   12 ambiguity (hoặc architect chốt phần kỹ thuật, Toàn phần hành vi).
2. Ngưỡng tỉ lệ JSONB/vật lý duy nhất 1,5× vs 2× (dissent A1) trước E6.
3. Ma trận sở hữu ghi + tiêu chí tắt API cũ + tuyên bố dữ liệu thật
   trước GĐ5 (E3/E4) — văn bản quyết định, probe đã sẵn sàng ép.
4. Bảng phân loại thay đổi định nghĩa P5.3 duyệt trước code recordmodel
   (lát C đang chạy — nếu code trước bảng, QA ghi dissent tại nghiệm thu C).
5. Đặc tả promotion đầy đủ E1 duyệt trước code recordstore (lát D đang
   chạy — tương tự, nghiệm thu D đối chiếu P1.1–P1.6).
6. Integrator: check-index --write + arch-gate EC2; Testcontainers
   PostgreSQL artifact kiểm chứng từ jar thật (checklist S0 còn mở).

Ước tính 18–26 pw vẫn chưa chốt lại (dissent A8): ba probe rẻ P2.1/
P5.1/P3.1 mới có phần tĩnh/fixture ở báo cáo này; số thật cần stack +
dữ liệu mẫu đầy đủ. QA F không tự nới/cắt phạm vi.
