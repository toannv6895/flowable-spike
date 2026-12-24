# GĐ6 core generic — hợp đồng đóng băng architect: builder + Excel + in/báo cáo + template

Ngày: 2026-12-24. Trạng thái: **ĐÓNG BĂNG cho 4 đội dev song song**.
Neo: main `fe8ece9` (GĐ5 đã vào: cổng `DataAccessGate`, migration tới
`V46__data_access_policy.sql`), `docs/architect-rules.md`,
`docs/core-generic/gd1-design.md` … `gd5-design.md`, bản nháp GĐ6 trước
đó trong cùng thư mục (nội dung sản phẩm giữ, tài liệu này bổ sung hợp
đồng thi công: module/class/API/cụm file/QA). Kế hoạch gốc
`ke-hoach-core-generic-2026-12-23.md` §GĐ6: nghiệm thu (a)–(e), ước
tính 16–24 pw, điều kiện dừng builder phình.

Nguyên tắc không thương lượng:

1. **Builder chỉ là bề mặt soạn của hợp đồng đã đóng băng GĐ1–GĐ5.**
   Mọi thứ builder tạo đi qua đúng validator + publish + cổng phân
   quyền như API. Không đường tắt "builder ghi thẳng", không API
   builder riêng ghi định nghĩa/hành động/chính sách.
2. **Mọi bề mặt dữ liệu mới (Excel, báo cáo, in, template) đi qua một
   cổng duy nhất** `DataAccessGate.authorize(...)` của GĐ5
   (`recordstore.api`). Không truy vấn vòng, không đếm nhanh toàn
   tenant, không mặt nạ phía frontend thay cho cổng.
3. Người thiết kế không gõ biểu thức, không dán JSON, không thấy tên
   công nghệ, mã lỗi thô, UUID thô. Biểu thức/JSON AST là dạng lưu trữ
   phía sau, sinh từ chọn trường + toán tử + giá trị.
4. Core vẫn **business-blind**: không khái niệm miền (tồn kho, phép,
   đơn hàng…) trong class/API/bảng mới. Template mẫu là dữ liệu đóng
   gói, không phải code miền.

## 1. Quyết định module / tầng / cạnh phụ thuộc

### 1.1 Không thêm module backend mới ở GĐ6

- Builder = frontend + API hiện có (§3). Không module `recordbuilder`
  phía server: draft/validate/publish/dry-run/simulate đã tồn tại.
- Excel + báo cáo + mẫu in + template = năng lực trên bản ghi, đặt
  trong `modules/platform/recordstore` theo đúng lớp của
  architect-rules §2 (`api` phẳng là cửa duy nhất, `application`,
  `http`, `infrastructure`). Lý do: chúng cần cổng GĐ5, executor hành
  động GĐ2, aggregate GĐ1/GĐ5 và publish định nghĩa/chính sách — tất
  cả đã ở recordstore/recordmodel; module mới sẽ phải mở thêm cạnh
  platform→platform và chạm root pom/index/baseline mà không thêm
  ranh giới thật. Đổi lại recordstore phình: **trigger xét tách**
  ghi ở §9.
- Frontend: thư mục mới theo đội (§7), dùng `frontend/src/ui` +
  token/design system hiện có, không thư viện UI/biểu đồ mới ở v1
  (biểu đồ cột/đường vẽ bằng component sẵn có hoặc SVG tự vẽ trong
  thư mục của đội B).

### 1.2 Cạnh phụ thuộc đóng băng

| Cạnh | Trạng thái | Ghi chú |
|---|---|---|
| recordstore → recordmodel, expression, kernel | đã có | không đổi |
| recordstore → `org.apache.poi:poi-ooxml` | **mới, chỉ đội C** | version đã quản ở root pom (`poi.version` 5.4.1, đang dùng ở `content`); integrator thêm dependency vào `modules/platform/recordstore/pom.xml` + hàng `tools/arch/import-artifact.tsv` nếu chưa có; đội C không tự sửa pom |
| masterdata → recordstore (`api` phẳng) | **mới, chỉ đội D, có điều kiện §6.3** | platform→platform hợp lệ theo tầng nhưng là cạnh ratchet mới: integrator cập nhật baseline + `modules/README.md` trong cùng diff tích hợp; chỉ import `recordstore.api`, cấm lớp nội bộ |
| frontend → API §3 | đã có mẫu | client riêng từng đội, không sửa `api/client.ts` dùng chung ngoài integrator |
| Mọi cạnh khác | **cấm** | cạnh mới ngoài bảng = dừng, hỏi architect + ADR (architect-rules §3/§9) |

Không ai chạm: root `pom.xml` (trừ integrator cho poi đã nêu),
`modules/README.md`, `tools/arch/*`, baseline ratchet, `app/` —
integrator giữ (architect-rules §9).

### 1.3 Migration phân bổ số trước (Flyway forward-only)

| Số | Đội | Bảng |
|---|---|---|
| V47 | C | `record_excel_job`, `record_excel_import_row` (hoặc gộp một bảng job + kết quả dòng JSONB — đội C chốt trong diff, tên bảng giữ tiền tố `record_excel_`) |
| V48 | B | `record_report_definition`, `record_print_template` |
| V49 | D | `record_template_install` |
| — | A | không migration |

Số đã phân bổ không đội nào dùng hộ; đội không cần migration thì số
đó bỏ trống (Flyway chịu khoảng trống), không tái dùng cho việc khác.

## 2. Hợp đồng dùng chung mọi đội

- **Danh tính**: actor dựng từ principal đã xác thực qua mẫu
  `ActorFactory` (recordstore/http) như GĐ5 F-G5-01; header chỉ ở
  profile dev khi không có principal; thiếu user/tenant = 403;
  không tenant mặc định ở bất kỳ tầng nào. Controller mới không tự
  đọc header danh tính ngoài `ActorFactory`.
- **Lỗi**: mã ổn định ở `recordstore.api` (mở rộng `ErrorCodes` /
  `DataAccessErrorCodes`, không đổi chuỗi mã cũ); thông điệp người
  dùng tiếng Việt nghiệp vụ, không lộ tồn tại hàng/loại ngoài phạm
  vi (404 thống nhất như GĐ5), không lộ giá trị trường ẩn trong lỗi.
- **Trường ẩn/sensitive**: cấm ở mọi vị trí (cột Excel, groupBy,
  measure, filter, nhãn in, cột mẫu nhập, facet, gợi ý) qua
  `CompiledAccess` + `assertFieldQueryable`; chỉ
  `readableFieldsUniform` truy vấn/xuất được; `partialFields` chỉ
  cắt theo hàng ở màn chi tiết/in một bản ghi. Sensitive/taint vắng
  khỏi EXPORT/AGGREGATE/SEARCH kể cả admin (GĐ5 §4) — Excel/báo cáo
  kế thừa nguyên văn, không ngoại lệ mới.
- **Version/publish**: định nghĩa báo cáo/mẫu in/template cài đặt
  theo mẫu draft→publish đóng băng version + `contentHash` SHA-256
  trên JSON chuẩn hoá như chính sách GĐ5; sửa là version mới.
- **Audit**: mọi nhập/xuất/in/chạy báo cáo/cài template ghi audit
  (actor, tenant, loại, số dòng, policy version, kết quả) qua cơ chế
  audit hiện có của recordstore; không ghi giá trị trường sensitive
  vào audit/log.
- **Giới hạn (governor)**: mọi trần (dòng, byte, thời gian, số cột)
  là hằng số có tên trong class `*Limits` của đội sở hữu, lỗi vượt
  trần nêu rõ trần bằng tiếng Việt; không cắt lặng (CSV export hiện
  tại đã có cờ truncated — Excel giữ tinh thần: hoặc đủ, hoặc báo
  cắt tường minh).

## 3. API đóng băng

Đường dẫn hiện có **giữ nguyên, không đổi ngữ nghĩa**:
`/api/records/definitions…` (recordmodel: CRUD draft/validate/publish/
versions/dirty-check), `/api/records/{typeKey}/instances…`, `query`,
`aggregate`, `transition`, `GET /{typeKey}/export` (CSV GĐ5),
`/api/record-actions/definitions…` + `execute`/`dry-run`/`available`,
chính sách phân quyền + `simulate` (recordstore `ApiPaths`).
API mới chỉ thêm, đặt hằng số trong `ApiPaths` của module sở hữu
(đội sở hữu sửa file đó; hai đội cùng cần thì integrator gộp —
xem phân công §7: `recordstore/http/ApiPaths.java` thuộc đội C,
đội B/D khai hằng số trong file `*ApiPaths.java` riêng của mình để
không chạm nhau).

### 3.1 Builder (đội A) — không API ghi mới

- Soạn loại/trường/quan hệ/vòng đời: `PUT definitions/{key}` (draft)
  → `POST …/validate` → `POST …/publish`; lỗi validator hiện tại
  đúng trường/thẻ gây lỗi. `dirty-check` cho cảnh báo breaking +
  số bản ghi ảnh hưởng **trong phạm vi designer thấy được**.
- Soạn hành động: `/api/record-actions/definitions` draft/validate/
  publish + `dry-run` chạy thử (không ghi thật, không tiêu khoá
  idempotency — ngữ nghĩa GĐ2 giữ nguyên).
- Soạn chính sách: draft chính sách GĐ5 + `simulate` **bắt buộc
  trước publish ở tầng UI** (nút publish khoá tới khi mô phỏng chạy
  trên đúng hash draft hiện tại; sửa draft sau mô phỏng thì phải mô
  phỏng lại). Không đổi API chính sách GĐ5 để ép việc này phía
  server ở GĐ6 — QA kiểm ở UI + ghi nhận là carry-over có tên nếu
  muốn ép server sau.
- Danh bạ chủ thể (người/nhóm/đơn vị/vai trò) cho builder chính sách
  và chọn nhóm gọi hành động/chuyển trạng thái: dùng API
  identity/org hiện có, **không gõ mã tay**. Nếu API hiện có thiếu
  một danh sách (vd nhóm), đội A báo integrator như gap có tên,
  không tự thêm endpoint vào module identity/org.
- Quyền thiết kế tách quyền dữ liệu (GĐ5 F-G5-03): publish + đổi cờ
  an toàn (sensitive/projectable/searchable/aggregatable/unique/
  indexed, `callerGroups`, `allowedGroups`) chỉ admin/designer;
  builder ẩn/khoá các công tắc đó theo quyền và giải thích bằng một
  câu ngắn, không hiện rồi để server từ chối lặng.

### 3.2 Màn danh sách / chi tiết bản ghi (đội A)

- Danh sách: `POST /{typeKey}/query` (lọc/sắp/phân trang qua cổng
  READ; trường ẩn bị cấm ở filter/sort phía server, UI không chào
  trường ẩn làm cột/bộ lọc). Tổng + pager dính viewport, tìm kiếm/
  lọc rõ phạm vi, trạng thái một mục/rỗng/lỗi đúng UI Gate.
- Chi tiết: `GET instances/{id}` (mặt nạ theo hàng), children/
  relations/history/movements/balances theo API hiện có; nút hành
  động từ `GET /api/record-actions/available` + `execute`; chuyển
  trạng thái qua `transition`. Reference đích ngoài phạm vi: hiện
  id + cờ ẩn, không nhãn (GĐ5 §6.3).
- Tạo/sửa: `POST/PUT instances` qua cổng CREATE/UPDATE; payload
  trường cấm bị server chối nêu trường — UI chỉ chào trường
  `writableFieldsUniform`/theo hàng mà actor ghi được.

### 3.3 Excel nhập/xuất (đội C) — API mới dưới `/api/records`

| Endpoint | Ngữ nghĩa đóng băng |
|---|---|
| `GET /{typeKey}/excel/template` | Mẫu nhập sinh từ định nghĩa + quyền ghi của actor: cột chỉ trường ghi được, không computed/movement/rollup/ẩn/sensitive; trang hướng dẫn ngắn VI/EN; cần CREATE (hoặc UPDATE nếu mẫu cập nhật) |
| `POST /{typeKey}/excel/export` | Tạo job xuất: thân gồm cột chọn (chỉ `readableFieldsUniform`, không sensitive) + bộ lọc như query thường; cần thao tác EXPORT qua cổng; trả `jobId` |
| `GET /{typeKey}/excel/jobs/{jobId}` | Trạng thái job (QUEUED/RUNNING/DONE/FAILED), số dòng, lỗi nghiệp vụ |
| `GET /{typeKey}/excel/jobs/{jobId}/download` | Tải file: **kiểm lại quyền EXPORT + predicate hiện tại**; thu hồi quyền sau khi job xong thì tải bị chặn (link chết); chỉ actor tạo job hoặc admin tenant |
| `POST /{typeKey}/excel/import/preview` | Upload xlsx, kiểm toàn bộ, **không ghi**: báo lỗi theo dòng/cột, số dòng sẽ vào, chế độ tạo-mới/cập-nhật-theo-khoá-nghiệp-vụ tường minh; trả `previewId` + hash file |
| `POST /{typeKey}/excel/import/{previewId}/confirm` | Ghi theo lô: mỗi dòng một lệnh canonical qua cổng ghi (predicate create/update, trường cấm, reference, unique kiểm như API); khoá idempotency = lô + khoá nghiệp vụ/dòng; chạy lại cùng file không nhân đôi; dòng tốt vào đủ, dòng lỗi không vào, báo cáo cuối theo dòng |

- Xuất đồng bộ được phép khi dưới trần đồng bộ (hằng số đội C, mặc
  định đề xuất 5.000 dòng) nhưng vẫn qua cùng đường job để một ngữ
  nghĩa quyền/audit; xuất 50.000 dòng < 60 giây là cổng nghiệm thu.
- File xuất: tiêu đề nhãn VI/EN theo locale yêu cầu, số thập phân là
  kiểu số Excel (không chuỗi, không float), ngày là kiểu ngày, kèm
  trang thông tin (ai xuất, khi nào, bộ lọc dạng đọc được, số dòng,
  policy version) để đối soát. Chống formula injection: ô chuỗi bắt
  đầu `= + - @` tab/CR phải được trung hoà ở cả xlsx lẫn CSV hiện có
  nếu đội C chạm đường CSV (không chạm thì ghi finding cho
  integrator, không sửa lặng file đội khác).
- Nhập: chỉ `.xlsx`, trần byte/dòng/cột tường minh, từ chối macro/
  liên kết ngoài/công thức trong ô dữ liệu (đọc giá trị đã lưu,
  không đánh giá công thức), chống zip-bomb/XXE qua cấu hình POI an
  toàn. Dòng con: một trang cha + một trang con nối bằng khoá
  nghiệp vụ cha; chính sách lô duy nhất tuyên bố trên màn hình
  trước khi chạy (mặc định: cha vào được thì vào, dòng con lỗi báo
  riêng, không xoá cha đã vào).
- File nhập giữ theo thời hạn cấu hình, tải lại chỉ người nhập/
  admin; hết hạn thì xoá file, giữ audit + báo cáo lỗi.

### 3.4 Báo cáo + mẫu in (đội B) — API mới

| Endpoint | Ngữ nghĩa đóng băng |
|---|---|
| `GET/POST /api/record-reports/definitions`, `GET/PUT …/{key}`, `POST …/{key}/validate|publish`, `GET …/{key}/versions` | Định nghĩa báo cáo version hoá: một loại nguồn, chiều nhóm, chỉ tiêu đếm/tổng/trung bình/min/max trên trường aggregatable đọc đồng nhất, bộ lọc chọn trường+toán tử, chiều thời gian ngày/tuần/tháng/quý/năm trên trường ngày |
| `POST /api/record-reports/{key}/run` | Chạy bằng quyền người xem: cổng AGGREGATE, tổng sau predicate, trường ẩn/sensitive cấm ở groupBy/measure/filter; chia sẻ báo cáo không chia sẻ dữ liệu — số khác nhau theo phạm vi là đúng, ghi rõ trên màn hình |
| `POST /api/record-reports/{key}/export` | Xuất Excel kết quả **đã qua cổng** của lần chạy (không truy vấn lại vòng quyền); dùng chung writer xlsx của đội C qua hợp đồng §5.2, không viết writer thứ hai |
| `GET/POST /api/record-print-templates`, `GET/PUT …/{key}`, `POST …/{key}/publish` | Mẫu in một bản ghi: tiêu đề, bảng trường chọn, bảng dòng con, tổng; dựng bằng chọn trường, không soạn thảo tự do kiểu Word ở v1 |
| `GET /api/record-print-templates/{key}/render/{typeKey}/{id}` | Dữ liệu in đã qua cổng READ theo hàng + trường tại thời điểm in; trường ẩn vắng cả nhãn; frontend dựng trang in (print CSS) — **PDF phía server không thuộc v1**, in/lưu PDF bằng trình duyệt |

Chưa gồm: BI kéo-thả đầy đủ, join nhiều loại tuỳ ý, chỉ tiêu suy
diễn ngoài aggregate đóng băng, PDF server, chữ ký/số hoá chứng từ.

### 3.5 Template generic (đội D) — API mới

| Endpoint | Ngữ nghĩa đóng băng |
|---|---|
| `GET /api/record-templates` | Danh sách gói template có sẵn (mã, tên VI/EN, version, mô tả ngắn, miền mẫu) |
| `POST /api/record-templates/{key}/preview` | Xem trước diff cài vào tenant: loại/hành động/chính sách/báo cáo/mẫu in nào tạo mới, trùng mã xử lý ra sao, dữ liệu mẫu bao nhiêu dòng; không ghi |
| `POST /api/record-templates/{key}/install` | Cài một thao tác: thứ tự loại → hành động → chính sách → báo cáo/mẫu in → dữ liệu mẫu; mỗi bước qua đúng publish/cổng như API thường; idempotent theo (tenant, templateKey, templateVersion); lỗi giữa chừng báo bước lỗi + trạng thái từng phần, chạy lại tiếp tục được, không nhân đôi |
| `GET /api/record-templates/installs` | Lịch sử cài của tenant (ai, khi nào, version, kết quả) |

- Gói template là **dữ liệu** (JSON trong
  `modules/platform/recordstore/src/main/resources/record-templates/<key>/`),
  không code miền. Trùng mã loại đã có trong tenant: mặc định
  **không ghi đè** — preview nêu trùng và cài bị chặn cho phần trùng
  trừ khi người cài chọn nhân bản mã (hậu tố) tường minh; quyết định
  này đóng băng, đổi phải qua architect.
- Gỡ template không xoá dữ liệu đã phát sinh; v1 không có uninstall
  xoá định nghĩa (chỉ retire như vòng đời thường).
- Hai gói nghiệm thu: (1) quản lý mini (danh mục tham chiếu, chứng
  từ nhiều dòng, biến động, duyệt có SoD, phân quyền theo vùng, báo
  cáo tổng, mẫu in) — dựng lại toàn bộ chỉ bằng UI là cổng (a);
  (2) ngày phép (đơn, số dư biến động, duyệt trưởng đơn vị, predicate
  theo đơn vị org) — miền ngoài ERP. Gói thứ ba không chuẩn bị trước
  (người thiết kế thật dựng tại nghiệm thu (e)).
- Dữ liệu mẫu của template đi qua cổng ghi như nhập Excel (không
  seed thẳng bảng), đánh dấu nguồn template để phân biệt dữ liệu thật.

## 4. Builder — hợp đồng màn hình (đội A)

Màn hình đóng băng (desktop + mobile 390, ít chữ, icon đoán được,
một mục/rỗng/lỗi, VI/EN đủ, không tên công nghệ):

1. **Danh sách loại bản ghi**: lọc theo quyền thiết kế; tạo loại
   (tên VI/EN, mã tự sinh sửa được trước publish đầu, mẫu khởi đầu:
   trống / danh mục tham chiếu / chứng từ có dòng con / loại có
   biến động).
2. **Soạn loại**: trường thêm bằng form (nhãn, kiểu chọn từ danh mục
   đóng băng GĐ1: chữ, số thập phân, ngày, đúng/sai, chọn một,
   tham chiếu loại khác, tập dòng con, quan hệ nhiều-nhiều; bắt
   buộc/duy nhất/tìm kiếm được/tổng hợp được); cờ sensitive là mục
   riêng có cảnh báo hệ quả + cần quyền designer/admin khi đổi trên
   loại đã có dữ liệu. Trường tính toán/rollup/biến động dựng bằng
   chọn trường nguồn + phép; biểu thức sinh ra hiện dạng câu đọc
   được, không sửa tay, không ô gõ biểu thức.
3. **Vòng đời**: trạng thái là thẻ, chuyển đổi chọn từ–đến + nhãn
   nút + nhóm được gọi (chọn từ danh bạ) + guard chọn
   trường+toán tử+giá trị/hằng/thuộc tính người dùng; trạng thái
   khoá là công tắc có giải thích.
4. **Soạn hành động**: đích + đầu vào khai bằng form + dãy bước chọn
   từ danh mục đóng băng GĐ2 (kiểm tra, tạo, sửa, chuyển trạng thái,
   ghi/đảo biến động, lặp dòng con/mảng); gán trường bằng chọn nguồn
   (đầu vào/đích/hằng/kết quả bước trước), không gõ `$input.x`;
   `when`/assert chọn trường+toán tử+giá trị, thông điệp lỗi tiếng
   Việt; bảng phạm vi dữ liệu tự suy (loại chạm × thao tác × trường
   đọc/ghi) designer xác nhận khi publish; chạy thử dry-run hiện
   tập ghi dự báo trước→sau.
5. **Soạn chính sách quyền**: grant theo §3.1; predicate dựng chọn
   trường + toán tử + nguồn giá trị (hằng / thuộc tính chủ thể trong
   allowlist GĐ5 / tập thành viên), VÀ/HOẶC/phủ định có ngoặc trực
   quan, câu predicate dạng đọc được; bảng trường × mức ẩn/đọc/ghi,
   sensitive khoá cứng export/search/sự kiện kèm lý do; mô phỏng
   bắt buộc trước publish (§3.1) + so sánh trước/sau (ai thêm/mất
   quyền) + cảnh báo predicate luôn đúng kèm export trên loại có
   sensitive, grant mồ côi, trần grant. Grant legacy từ
   `allowedGroups` hiện thành grant sinh sẵn để rà trong cùng màn.
6. **Xem trước + version**: form nhập sinh từ định nghĩa như người
   dùng cuối thấy, dữ liệu mẫu tách dữ liệu thật; draft tự lưu;
   lịch sử version diff dạng bảng trường thay đổi; publish breaking
   cần xác nhận tường minh kèm danh sách thay đổi.
7. **Danh sách/chi tiết bản ghi** theo §3.2 — đây là bề mặt người
   dùng cuối của loại đã publish, không phải màn thiết kế.

Component chọn trường+toán tử+giá trị là **một component dùng chung**
trong thư mục đội A (`recordbuilder/shared/`), dùng cho guard,
predicate, bộ lọc báo cáo/Excel khi các đội kia cần — đội B/C import
từ đó theo props đóng băng §5.3, không tự viết bản thứ hai.

## 5. Class đóng băng theo đội

Tên class dưới đây là hợp đồng: đổi tên/dời lớp phải báo architect
trước khi dev song song dựa vào. DTO qua biên là `record`, port hậu
tố `Port`, hằng số chuỗi trong class hằng số (không rải literal).

### 5.1 Đội A — builder + màn bản ghi (frontend thuần)

- `frontend/src/components/recordbuilder/`:
  `RecordTypeListPanel.tsx`, `RecordTypeBuilderPanel.tsx`,
  `FieldEditor.tsx`, `LifecycleEditor.tsx`,
  `RecordActionBuilderPanel.tsx`, `DataAccessPolicyBuilderPanel.tsx`,
  `PolicySimulatePanel.tsx`, `RecordListPanel.tsx`,
  `RecordDetailPanel.tsx`, `shared/FieldOperatorValuePicker.tsx`,
  `shared/SubjectPicker.tsx`, `shared/ReadableSentence.tsx`
  (câu đọc được cho biểu thức/predicate), `builderLogic.ts` +
  `builderLogic.test.ts` (sinh JSON định nghĩa/hành động/predicate
  từ form — logic thuần, test không cần server).
- `frontend/src/api/recordBuilder.ts` — client typed cho §3.1/3.2.
- Không file backend. Gap API phát hiện khi làm = báo integrator,
  không tự thêm endpoint.

### 5.2 Đội C — Excel (recordstore + frontend)

Backend `com.example.spike.recordstore`:
- `api/`: `ExcelExportRequest`, `ExcelImportPreview`,
  `ExcelImportResult`, `ExcelJobView`, `ExcelRowError` (records),
  `RecordExcelService` (cửa công khai cho đội B xuất báo cáo:
  `writeWorkbook(rows, columns, info)` dạng port hẹp — đội B chỉ
  phụ thuộc interface này, không POI trực tiếp).
- `application/`: `RecordExcelServiceImpl`, `ExcelExportJobRunner`,
  `ExcelImportService`, `ExcelLimits`.
- `infrastructure/`: `PoiWorkbookWriter`, `PoiWorkbookReader`,
  `JdbcExcelJobRepository`.
- `http/`: `RecordExcelController` + hằng số vào `ApiPaths.java`
  hiện có của recordstore (đội C sở hữu file này ở GĐ6).
- Migration `V47__record_excel_job.sql`.
Frontend: `frontend/src/components/recordexcel/`
(`ExcelExportPanel.tsx`, `ExcelImportPanel.tsx`, `excelLogic.ts` +
test), `frontend/src/api/recordExcel.ts`.

### 5.3 Đội B — báo cáo + in (recordstore + frontend)

Backend:
- `api/`: `ReportDefinition`, `ReportRunRequest`, `ReportRunResult`,
  `PrintTemplateDefinition`, `PrintRenderView` (records).
- `application/`: `RecordReportService`, `RecordPrintService`,
  `ReportLimits`.
- `infrastructure/`: `JdbcReportDefinitionRepository`,
  `JdbcPrintTemplateRepository`.
- `http/`: `RecordReportController`, `RecordPrintController`,
  `ReportApiPaths.java` (file hằng số riêng).
- Migration `V48__record_report_print.sql`.
Frontend: `frontend/src/components/recordreports/`
(`ReportBuilderPanel.tsx`, `ReportRunPanel.tsx`,
`PrintTemplateBuilderPanel.tsx`, `PrintRecordView.tsx`,
`reportLogic.ts` + test), `frontend/src/api/recordReports.ts`.
Props component dùng chung đội A đóng băng:
`FieldOperatorValuePicker({fields, value, onChange, allowSubjectAttr})`
— đội B/C dùng đúng chữ ký này; đội A đổi chữ ký phải báo trước khi
B/C dựa vào (integrator chốt thứ tự merge A-shared trước).

### 5.4 Đội D — template + Master Data hội tụ

Backend:
- `api/`: `RecordTemplateSummary`, `TemplateInstallPreview`,
  `TemplateInstallResult` (records).
- `application/`: `RecordTemplateService`, `TemplatePackageLoader`,
  `TemplateInstallExecutor`.
- `infrastructure/`: `JdbcTemplateInstallRepository`,
  `ClasspathTemplatePackageRepository`.
- `http/`: `RecordTemplateController`, `TemplateApiPaths.java`.
- `src/main/resources/record-templates/mini-management/…`,
  `record-templates/leave-request/…` (JSON định nghĩa/hành động/
  chính sách/báo cáo/mẫu in/dữ liệu mẫu).
- Migration `V49__record_template_install.sql`.
Frontend: `frontend/src/components/recordtemplates/`
(`TemplateGalleryPanel.tsx`, `TemplateInstallPanel.tsx`,
`templateLogic.ts` + test), `frontend/src/api/recordTemplates.ts`.

## 6. Master Data hội tụ (đội D, có điều kiện)

1. Danh mục dùng chung = loại bản ghi tham chiếu (`referenceable`
   GĐ5) tạo bằng builder mẫu "danh mục tham chiếu" (§4.1); không hai
   nguồn sự thật.
2. API master-data cũ (`/api/master-data/…`) thành **adapter đọc**
   trên loại tham chiếu tương ứng khi tenant đã cài template/danh
   mục hội tụ; tenant chưa hội tụ giữ hành vi cũ nguyên trạng.
3. Điều kiện cạnh: adapter đặt trong `masterdata` chỉ được import
   `recordstore.api` (cạnh mới §1.2, integrator baseline). Nếu khi
   thi công adapter cần lớp nội bộ recordstore hoặc tạo vòng phụ
   thuộc, **dừng phần adapter**, giữ nguyên masterdata cũ và ghi
   carry-over — không mở cạnh lậu để kịp tiến độ.
4. Ghi master-data cũ (import/sửa item) sau hội tụ đi qua cổng ghi
   bản ghi; không ghi thẳng bảng cũ cho danh mục đã hội tụ.

## 7. Cụm file rời cho 4 đội song song

Cây/nhánh đã có trên EC2: `~/work/gd6-a` (`gd6-a-builder`),
`~/work/gd6-c` (`gd6-c-excel`), `~/work/gd6-d` (`gd6-d-template`)
đều ở `fe8ece9`; đội B tạo `~/work/gd6-b` nhánh `gd6-b-report` từ
cùng mốc. Architect ở `~/work/gd6-architect`
(`gd6-architect-design`), không push main.

| Đội | Sở hữu độc quyền | Không chạm |
|---|---|---|
| A builder | `frontend/src/components/recordbuilder/**`, `frontend/src/api/recordBuilder.ts` | backend mọi module; `App.tsx`/`DesignShell.tsx` (integrator gắn route) |
| B báo cáo/in | recordstore `api/Report*`, `api/Print*`, `application/RecordReport*`, `application/RecordPrint*`, `infrastructure/JdbcReport*`, `infrastructure/JdbcPrint*`, `http/RecordReport*`, `http/RecordPrint*`, `http/ReportApiPaths.java`, V48, `frontend/src/components/recordreports/**`, `frontend/src/api/recordReports.ts` | `ApiPaths.java` recordstore (của C), thư mục đội khác |
| C Excel | recordstore `api/Excel*`, `api/RecordExcelService.java`, `application/*Excel*`, `infrastructure/Poi*`, `infrastructure/JdbcExcel*`, `http/RecordExcelController.java`, `http/ApiPaths.java`, V47, `frontend/src/components/recordexcel/**`, `frontend/src/api/recordExcel.ts` | pom (integrator thêm poi), thư mục đội khác |
| D template | recordstore `api/*Template*`, `application/*Template*`, `infrastructure/*Template*`, `http/RecordTemplateController.java`, `http/TemplateApiPaths.java`, `resources/record-templates/**`, V49, `frontend/src/components/recordtemplates/**`, `frontend/src/api/recordTemplates.ts`, adapter masterdata §6 (chỉ file adapter mới trong masterdata) | `MasterDataServiceImpl` hiện có ngoài điểm adapter đã thỏa thuận integrator |
| Integrator | root pom, `modules/README.md`, `tools/arch/*` + baseline, `App.tsx`, `DesignShell.tsx`, i18n dùng chung, `api/client.ts`, thứ tự merge, `arch-gate` | — |

Quy tắc chạm file dùng chung: cần sửa file ngoài cụm của mình =
dừng, ghi yêu cầu cho integrator trong báo cáo đội, không sửa lặng.
Test của đội nằm trong cụm của đội (backend test cùng module
recordstore theo mẫu hiện có; frontend `*.test.ts` cạnh logic).
Thứ tự merge đề xuất: A-shared (picker) → C (writer xlsx cho B) →
B → D → A-full; integrator chốt lại theo tiến độ thật, hợp đồng
§3/§5 không đổi theo thứ tự.

## 8. Tiêu chí QA đối kháng (cổng đóng GĐ6)

QA độc lập, oracle viết trước, ma trận T-ACC GĐ5 chạy lại trên bề
mặt mới. Tối thiểu:

1. **Rò quyền bề mặt mới**: actor × thao tác × {Excel xuất/nhập,
   báo cáo, in, template preview/install, builder} — trường
   ẩn/sensitive vắng cả cột/nhãn/trang thông tin/lỗi; filter/sort/
   groupBy/measure trên trường ẩn bị chối không oracle; aggregate
   báo cáo sau predicate; thu hồi quyền giữa job xuất và lúc tải;
   chia sẻ báo cáo cho actor hẹp hơn không nới số; in bản ghi ngoài
   phạm vi = 404 thống nhất; template preview không lộ số bản ghi
   toàn tenant; designer không phải admin dữ liệu không publish
   được cờ an toàn, thành viên `allowedGroups` không publish.
2. **Excel đối kháng**: formula injection (`=`, `+`, `-`, `@`, tab),
   xlsx chứa macro/liên kết ngoài/công thức/zip-bomb/XXE, file quá
   trần, trùng tiêu đề cột, cột lạ/thiếu, số thập phân mất chính
   xác, ngày lệch múi giờ, reference theo nhãn trùng nhau, cập nhật
   theo khoá nghiệp vụ chạm hàng ngoài phạm vi, unique oracle qua
   thông điệp lỗi nhập, chạy lại cùng file + cùng preview confirm
   hai lần không nhân đôi, preview rồi sửa file rồi confirm bằng
   preview cũ bị chặn bởi hash, nhập 10.000 dòng có lỗi gieo sẵn
   báo đúng dòng/cột và dòng tốt vào đủ, xuất 50.000 dòng < 60 giây
   tổng đối soát khớp aggregate cùng bộ lọc.
3. **Builder đối kháng**: nhãn/mã chứa ký tự phá JSON/HTML, biểu
   thức sinh ra từ picker luôn type-check hoặc lỗi tại chỗ tiếng
   Việt, predicate luôn đúng + export bị cảnh báo, mô phỏng rồi sửa
   draft thì publish khoá lại, dry-run không ghi/không tiêu
   idempotency, publish breaking hiện đúng phạm vi ảnh hưởng,
   dựng lại template mini chỉ bằng UI 0 vòng API 0 JSON dán tay
   (Playwright desktop/mobile, pageerror 0, screenshot từng màn).
4. **Template đối kháng**: cài trùng mã, cài hai lần, lỗi giữa
   chừng rồi chạy lại, cài template tenant A không chạm tenant B,
   dữ liệu mẫu qua cổng (actor cài thiếu quyền ghi thì phần dữ liệu
   mẫu báo lỗi tường minh, không seed vòng), nâng cấp template có
   dữ liệu + tuỳ biến không mất dữ liệu hoặc báo chặn rõ.
5. **UI Gate**: mọi màn mới qua constitution hiện hành — ít chữ,
   icon đúng nghĩa đoán được không hover, một pattern icon mỗi
   nhóm/cấp, trạng thái một mục/rỗng/lỗi/tải, mobile 390 không tràn,
   VI/EN không chuỗi cứng, không UUID/mã lỗi/tên công nghệ trên UI,
   tổng+pager dính ở danh sách lớn. Điểm harness không thay retest
   màn thật.
6. **Kiến trúc**: `tools/arch/arch-gate` xanh sau tích hợp; cạnh
   mới đúng bảng §1.2; import trực tiếp = khai trực tiếp; không
   class miền trong core (grep khái niệm template trong code
   recordstore ngoài resources phải bằng 0).

Nghiệm thu chương trình giữ nguyên kế hoạch §GĐ6 (a)–(e), gồm
người thiết kế thật dựng miền lạ ≥2/3 trong 4 giờ; thất bại ở (e)
kết luận tách "builder chưa đạt sản phẩm", không trộn thành đạt kỹ
thuật. Điều kiện dừng: builder phình thành dự án UI riêng → cắt
in/báo cáo (đội B) ra sau, giữ cổng template-chỉ-bằng-UI; **không
cắt mô phỏng chính sách** và không cắt cổng quyền của Excel.

## 9. Rủi ro + quyết định mở

| # | Rủi ro / quyết định | Xử lý đóng băng |
|---|---|---|
| R1 | recordstore phình thành god module (đã chứa store+action+gate+projection+journal) | GĐ6 chấp nhận có trigger: nếu sau GĐ6 recordstore vượt ngưỡng đội/integrator đo (class/file/dòng) hoặc thêm năng lực thứ 5 ngoài bản ghi, mở thiết kế tách `recordio`/`recordreport` riêng, không tách tiện tay trong GĐ6 |
| R2 | POI bộ nhớ khi xuất 50k dòng / nhập file lớn | writer streaming (SXSSF) + trần tường minh; đội C đo bộ nhớ trong nghiệm thu (c), không giữ toàn bộ workbook DOM cho xuất lớn |
| R3 | API danh bạ chủ thể identity/org thiếu danh sách nhóm/đơn vị cho picker | gap báo integrator (§3.1); builder không cho gõ mã tay làm đường vòng |
| R4 | Ép mô phỏng-trước-publish chỉ ở UI | ghi carry-over có tên; QA kiểm UI; ép server là thay đổi hợp đồng GĐ5, cần architect duyệt riêng |
| R5 | Cạnh masterdata → recordstore làm baseline/ratchet đổi | integrator cập nhật cùng diff; không đạt điều kiện §6.3 thì dừng adapter, giữ hành vi cũ |
| R6 | Bốn đội cùng cần route/i18n/client dùng chung | integrator sở hữu (§7); đội giao component entry đúng tên §5 để gắn cơ học |
| D6-1 | PDF in phía server | **chốt: không ở v1**, in trình duyệt; mở lại khi có nhu cầu chứng từ thật |
| D6-2 | Trùng mã khi cài template | **chốt: không ghi đè**, nhân bản mã tường minh (§3.5) |
| D6-3 | Khôi phục định nghĩa từ version cũ trong builder | ngoài v1: chỉ tiến version mới; xem diff version cũ được, publish lại bản cũ không |
| D6-4 | Trần đồng bộ xuất Excel + thời hạn giữ file nhập | đội C đề xuất hằng số, integrator chốt khi tích hợp; ngữ nghĩa job/quyền không đổi theo số |

## 10. Ngoài phạm vi GĐ6

BI kéo-thả đầy đủ, join nhiều loại, PDF server, đa ngôn ngữ ngoài
VI/EN, deny-rule chính sách (v2 GĐ5), ABAC biểu thức tuỳ ý ngoài
allowlist thuộc tính, agent/MCP runtime, khái niệm kế toán/ERP
trong core, sửa hợp đồng GĐ1–GĐ5 (mọi nhu cầu sửa = ADR riêng qua
architect, không gộp vào diff đội).
