# GĐ1 core generic — cổng gate3 (phần còn lại sau gate2)

Ngày 2026-12-24 (sáng ICT). Cây `~/workspace/flowable-core-generic`
branch local `core-generic-gd1` nền `c642e67`, nền cổng trước
`gd1-gate2.md`. Máy đo: local 1,5 CPU/6 GiB dùng chung (không phải
máy pilot/benchmark), Java 21, H2 cho differential API cũ, PostgreSQL
16.2 nhúng thử tại local (xem BLOCKED). EC2 tạm đã dựng rồi terminate
trong vòng này (mục Hạ tầng). **Không push** — chờ duyệt như thường trực.

## Verdict: gate3 PASS phần đo được tại local; GĐ1 tổng vẫn PARTIAL — chưa sẵn sàng mở GĐ2

| Hạng mục gate3 | Verdict | Bằng chứng chính |
|---|---|---|
| Differential API cũ phạm vi chạm | PASS | 46/46 bước hai phía lệch 0 (dictionary/data-objects/master-data, gồm lỗi, tenant chéo, audit, xoá) |
| Inventory endpoint + consumer | PASS (tĩnh) | Cũ 562 → mới 582 endpoint parse tĩnh, thêm đúng 20 `/api/records/**`, bớt 0; consumer tĩnh rerun |
| P5.1 bẩn fixture tổng hợp quy mô | PASS (tổng hợp) | 100.000 bản ghi, 13 lớp lỗi đúng manifest từng lô 10k, bẩn 34.000, analyzer 4,3s local; số bẩn thật vẫn chưa có |
| Row-predicate sàn tối thiểu | BLOCKED có lý do | Chưa có policy hàng trong định nghĩa/ActorContext; bench cũ là hình dạng giả; quyết định D3 trong `gd1-decision-pending.md` |
| 50 loại promotion trần | BLOCKED đo thật; phân tích tĩnh xong | Script sẵn sàng; trần tĩnh ~15 chỉ mục/loại → ~750 chỉ mục không partial trên bảng chung là rủi ro phải đo trước pilot |
| Telemetry/tiêu chí tắt API cũ | Đề xuất chờ chốt | Telemetry service đã có nhưng trong bộ nhớ, chỉ dataobject, chưa số gọi thật; đề xuất D2 |
| Ngữ nghĩa biểu thức | Decision chờ duyệt | `gd1-decision-pending.md` D1 (5 quyết định + 12 ambiguity theo khuyến nghị gate2), chưa đóng băng |
| QA rerun | PASS phạm vi chạm | Module test 76/76, arch-gate PASS, corpus/fuzz TS, arch static PASS; 1 test web lỗi do sandbox chặn mạng Java, không liên quan |

Chưa đóng GĐ1, không ghi sẵn sàng GĐ2: ba việc còn mở đều cần hoặc
quyết định (D1–D4) hoặc máy đo PostgreSQL thật được duyệt truy cập
(promotion 50 loại + predicate mẫu + dirty-check HTTP + http_probe
rerun trên PG). Mở GĐ2 trên nền này sẽ xây hành động/idempotency lên
ngữ nghĩa chưa đóng băng và trần chỉ mục chưa đo.

## Differential API cũ phạm vi chạm (E3)

Hai app build từ hai cây, DB H2 trống riêng, trạng thái LEGACY:
cũ `~/workspace/flowable-refactor` (trước GĐ1; trong phạm vi chạm,
masterdata identical, datadictionary khác đúng 1 file FieldDef,
dataobject là thay đổi GĐ1) cổng 18081; mới `c642e67` cổng 18082.
Script `qa/gd1/gate3_differential.py`: 46 bước xác định — dictionary
deploy/list/get/missing/validate đúng+sai/no-group 403; definition
deploy/list/get/missing; 10 instance create, create invalid 400,
missing definition 404, search all/q/filter/page2, get/missing,
lookup đúng (externalIdField) + missing, update + đọc lại, link
add/list, tenant khác list/definition, master-data
import/list/get/items/autocomplete, audit, delete + get-deleted 404,
search cuối. Chuẩn hoá id/timestamp/version. **Lệch 0/46**, mã trạng
thái khớp từng bước. Giới hạn ghi rõ: H2 + LEGACY, chưa phải
differential 565 endpoint toàn hệ trên PostgreSQL, và phân kỳ sau cắt
chuyển RECORD theo bảng P3.2 (devE §2) không nằm trong vòng này —
drill cắt chuyển/rollback đã PASS ở gate1.

Inventory tĩnh `qa/gd1/gate3_inventory.py` parse annotation +
ApiPaths hai cây: cũ 562, mới 582, thêm đúng 20 endpoint
`/api/records/**` (definitions 8 + instances/query/aggregate/
children/history/relations/restore 12), **bớt 0** — bề mặt API cũ
không đổi đường dẫn. Số 562 so tuyên bố nền 565: parser tĩnh sót
endpoint khai báo dạng khác (unresolved còn lại giống hệt hai cây),
không dùng số này thay differential HTTP toàn hệ. Consumer tĩnh
`consumer_inventory.py` rerun: data-objects/dictionary mỗi loại
4 file (frontend client + 2 test + ApiPaths), master-data 7 file,
dataObjectTask 5 file, service dataobject 15 file — khớp kiểm kê
devE §3; consumer ngoài repo vẫn chỉ đo được bằng telemetry chạy thật.

## P5.1 dữ liệu bẩn fixture tổng hợp quy mô (E5)

`LegacyDirtyDataAnalyzerScaleTest` (mới, regression thường trực) +
`qa/gd1/gate3_dirty_scale.py` (bản HTTP cùng manifest): 100.000 bản
ghi gieo xác định khối 100 — 66 sạch, 34 bẩn — phân tích 10 lô
10.000 đúng trần dirty-check. Manifest tổng: WRONG_TYPE 3.000,
MISSING_REQUIRED 6.000, NUMERIC_AS_STRING 3.000, INVALID_DATE 2.000,
UNKNOWN_ENUM 5.000, UNKNOWN_FIELD 5.000, INVALID_PATTERN 2.000,
OUT_OF_RANGE 2.000, BROKEN_REFERENCE 2.000, CHILD_DATA_EMBEDDED
2.000, DUPLICATE_BUSINESS_KEY 4.000, DUPLICATE_UNIQUE_FIELD 2.000,
DUPLICATE_EXTERNAL_ID 2.000; dirtyInstances 34.000. **Khớp đúng từng
lớp từng lô**, analyzer 4.316ms trên máy local dùng chung. Fixture
qf85ii tĩnh rerun: 21 model, 3 biểu thức plain, sample dirty tĩnh 0.
Giới hạn: đây là fixture tổng hợp thay bản sao dữ liệu thật theo chỉ
đạo gate3 — tỉ lệ bẩn thật, lớp lỗi ngoài manifest và trùng khoá
xuyên lô 10k (dirty-check không thấy) vẫn chưa đo; migration dry-run
trên dữ liệu thật vẫn là việc pilot.

## Row-predicate (E4 P4.4): BLOCKED có lý do

Sàn hiện tại tenant + allowedGroups mức loại fail-closed đã PASS
http_probe gate1/gate2. Predicate hàng chưa ép được vì không có
policy để ép: `ActorContext` chỉ tenant/user/groups/source,
`RecordTypeDefinition` chỉ allowedGroups; group `branch-hn` trong
`bench_list.py` không được code nào đọc — hình dạng
`list_with_row_predicate` cũ đo danh sách **không lọc** và sẽ rò nếu
coi là phân quyền, giữ nguyên BLOCKED thay vì báo số giả. Tự chế quy
ước group→giá trị trường trong code sản phẩm là quyết định ngữ nghĩa
bảo mật chưa duyệt. `gd1-decision-pending.md` D3 đưa hai phương án:
A khai `rowScopeField` + ánh xạ group→giá trị, store biên dịch vào
mọi đường đọc/ghi/count/aggregate/reference (khuyến nghị); B hoãn
GĐ5 kèm tuyên bố vận hành không đưa dữ liệu nhiều chi nhánh vào
trước GĐ5. Chi phí hình dạng predicate AND trên slot đo cùng script
promotion50 khi có máy PG (total đối chiếu SQL + leak trong trang).

## 50 loại promotion trần (E1 P1.1): BLOCKED đo thật, trần tĩnh đã rõ

Script `qa/gd1/gate3_promotion50.py` sẵn sàng: 50 loại × 5 indexed
TEXT + 2 aggregatable + 1 searchable, seed JSONB 2.000 dòng/loại
(loại nóng 200.000), kích hoạt registry, đo thời gian ready, số/kích
thước chỉ mục, lệch slot, INVALID, p95 list/channel-overflow/
predicate, ghi 100 create, và loại 51 với 5 aggregatable vượt trần
NUM=4 phải lỗi rõ. Chưa chạy được trên PostgreSQL thật (mục Hạ tầng).

Phân tích tĩnh từ DDL registry: mỗi loại như trên sinh ~15 chỉ mục
trên bảng chung — code unique: 2 sort + 1 unique partial; branch/
status/region auto-promotion: 2 sort mỗi trường; channel indexed thứ
5 hết slot TEXT=4: 1 chỉ mục biểu thức; amount/total: 2 sort mỗi
trường; name: 1 trigram GIN. 50 loại ≈ **750 chỉ mục**, trừ unique
partial theo (tenant, loại) còn lại không partial: mọi insert của
mọi loại cập nhật mọi chỉ mục, tạo chỉ mục quét toàn bảng chung.
Đây là trần thật của thiết kế hiện tại và khớp cảnh báo gate2 (mỗi
chỉ mục promoted 107–122MB ở 1,5M dòng). Trước pilot nhiều loại phải
đo write amplification này và quyết partial-index theo (tenant, loại)
+ ngân sách chỉ mục G6.3; không tuyên bố 50 loại đạt trần khi chưa đo.

## Telemetry, ngữ nghĩa, quyết định chờ duyệt

`docs/core-generic/gd1-decision-pending.md` gom D1 ngữ nghĩa biểu
thức (5 + 12 ambiguity theo khuyến nghị gate2), D2 telemetry/tiêu chí
tắt API cũ (đóng băng tính năng, bền hoá + phủ dictionary/master-data,
tắt theo tenant/definition với ngưỡng đề xuất, người quyết), D3
row-predicate A/B, D4 `__legacy_open__`/actor hệ thống/ba khoảng
trống hợp đồng. Hiện trạng telemetry: đếm ở lớp service dataobject
theo tenant/thao tác/consumer/chủ ghi/kết quả + systemActorCalls,
nhưng trong bộ nhớ, không endpoint đọc, chưa phủ
dictionary/master-data, chưa có số gọi thật — chưa tuyên bố tắt được.

## QA rerun

- Module test phạm vi chạm: expression 12 + recordmodel 35 (gồm
  dirty-scale mới) + recordstore 21 + dataobject 8 = **76/76 PASS**;
  datadictionary không có test riêng.
- `tools/arch/arch-gate` **PASS** (ratchet + DependencyGraph +
  check-index 223 cạnh); `arch_gate_qa.sh --static` PASS.
- Corpus: `corpus_check.py` PASS_WITH_GAPS (SHA corpus đổi so S0,
  gap đã biết từ gate1); fuzz compare TS 10.000 lệch 0; vitest
  expressionV2 11/11 + corpus 2/2.
- Build hai app jar thành công local; differential ở trên.
- Một test ngoài phạm vi (`JdkHttpTransportRedirectTest`, module web)
  lỗi timeout vì sandbox chặn mạng Java tới localhost — cùng nguyên
  nhân BLOCKED PostgreSQL dưới đây, không phải lỗi sản phẩm đã biết;
  ghi để không giấu.

## Hạ tầng: EC2 tạm + BLOCKED truy cập

EC2 tạm `m6i.2xlarge` ap-southeast-1 đã dựng đúng quy trình chi phí
thấp (keypair + SG SSH một IP riêng, tag terminate-after) nhưng SSH
vào máy cần approval và đã timeout, không retry theo quy định; máy
đã **terminate**, SG/keypair đã xoá, khoá local đã xoá, chi phí ước
tính < 0,1 USD. Local thay thế: PostgreSQL 16.2 nhúng chạy được qua
psql/python, nhưng tiến trình Java bị sandbox chặn socket trực tiếp
(kể cả 127.0.0.1, approval timeout) nên app profile postgres không
nối được DB; records API trên H2 trả 503 đúng thiết kế. Vì vậy
promotion50, predicate mẫu, dirty-check HTTP và http_probe trên PG
chưa rerun ở gate3 — bằng chứng PG gần nhất vẫn là gate2.

Lệnh chạy lại khi được duyệt SSH EC2 hoặc mạng Java local:

```bash
# app mới profile dev,postgres, index-poll 1s, DB trống; rồi:
QA_BASE_URL=http://<host>:18082 python3 qa/gd1/gate3_dirty_scale.py
QA_BASE_URL=http://<host>:18082 QA_PSQL="psql <url> -At" \
  python3 qa/gd1/gate3_promotion50.py
QA_BASE_URL=http://<host>:18082 python3 qa/gd1/http_probe.py --expect-ready
```

## File đã thêm/sửa

- `qa/gd1/gate3_differential.py`, `gate3_inventory.py`,
  `gate3_dirty_scale.py`, `gate3_promotion50.py` (mới).
- `modules/platform/recordmodel/.../LegacyDirtyDataAnalyzerScaleTest.java`
  (mới, regression P5.1 quy mô).
- `docs/core-generic/gd1-decision-pending.md`, báo cáo này.
- Không sửa code sản phẩm. Quét credential: không .pem/.key/.env
  thật trong cây; hit private-key là fixture test có sẵn từ main.
  Chưa push.
