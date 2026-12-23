# GĐ0 core generic — retest editor Từ điển/Dữ liệu gốc + ngân sách quy mô D9

Ngày 2026-12-23, QA GĐ0. Phạm vi theo chỉnh của Toàn 20:35: core generic trung tính
nghiệp vụ; miền quản lý/ERP mini chỉ là miền nghiệm thu, ngân sách quy mô diễn đạt
theo loại bản ghi/dòng con/đồng thời, không neo sản phẩm ERP.

## 0. Kết luận trước

**Editor: PASS trên stack hiện có — gap define-by-UI của Từ điển/Dữ liệu gốc không
tái hiện.** Cả selector nguyên văn qf85ii lẫn selector đúng đều dán JSON → lưu thật,
kiểm chứng bằng request/response + API list sau đó, pageerror 0. Kết luận phân loại:

- **Không phải lỗi UI thật ở đường lưu** (quan sát trực tiếp, stack refactor EC2
  `i-0ac01cee4ec1f310f`, backend container `flowable-refactor:6414c70` :8080,
  frontend vite preview :5173 — **khác** main `32044a2e` của qf85ii, xem giới hạn §1.4).
- **Selector qf85ii có một điểm mù thật nhưng không gây mất dữ liệu trong retest:**
  ở Dữ liệu gốc, `getByRole('button',{name:/Nhập|Import|Lưu/}).first()` trúng nút
  icon "Lưu tất cả tab chưa lưu (1)" ở chrome editor, không phải nút "Nhập" trong
  panel — nhưng save-all gọi đúng handler import nên vẫn lưu. Ở Từ điển, `.first()`
  trúng đúng nút "Triển khai" duy nhất.
- **Nguyên nhân qf85ii khả thi nhất (suy luận, không quan sát được nữa): payload tại
  thời điểm dán chưa hợp lệ + script không assert.** Báo cáo qf85ii tự ghi kiểu mảng
  viết `OrderLine[]` bị từ chối 400; retest nhánh payload sai cho đúng cơ chế đó:
  POST 400, lỗi hiện rõ trong UI, không lưu — mà script qf85ii vẫn tính bước là OK
  (không kiểm response/list, screenshot chụp sau khi đã rời editor). Nguyên nhân
  riêng của Dữ liệu gốc lần đó **chưa chứng minh được**; không gán cho selector vì
  cùng selector lưu được trong retest.
- **Gap define-by-UI còn thật, nhưng ở tầng builder chứ không phải đường lưu:**
  panel là editor danh sách toàn cục, không gắn với model vừa tạo (editor Từ điển
  hiện định nghĩa mẫu đang chọn, editor Dữ liệu gốc hiện JSON mẫu `loanTerms` bất kể
  model key vừa tạo; key trong JSON lệch key model không có cảnh báo). Dán JSON
  không tính là dựng bằng UI (§7 kế hoạch) — phần này vẫn nợ GĐ6 như kế hoạch đã ghi.

**D9: đề xuất chốt ngân sách pilot ở §2** (100.000 bản ghi/loại nóng, dòng con
p95 50 / trần cổng 200, 50 người đồng thời, 10 hành động/giây burst, list p95
< 300 ms phía server ở dữ liệu benchmark 1 triệu bản ghi, hành động p95 < 1 giây),
benchmark GĐ0 chạy ở 10× pilot. Đây là đề xuất QA chờ Toàn chốt, chưa phải quyết định.

## 1. Retest editor

### 1.1 Cách test

Playwright/Chromium headless trên EC2 (máy rỗi lúc test: load ~0, RAM trống ~28 GiB;
chạy `nice`, không sửa code, không đụng tenant UI Gate). Ba tenant riêng
`gd0-editor-20261223`, `gd0-editor-qf`, `gd0-editor-race` (H2 in-memory, restart
container là mất — không restart vì đội khác đang dùng stack). Identity dev-header
nhóm mặc định UI (`access-design,access-modeling-write,…`). Mỗi nhánh: tạo
workspace/app/model bằng UI như qf85ii → dán JSON → bấm nút → bắt mọi
request/response `/api/` → screenshot trước/sau bấm → đối chiếu API list.
Script: `retest.mjs`, `retest2.mjs`, `retest3.mjs` cùng thư mục báo cáo này.

Bốn nhánh: **A** selector/timing nguyên văn qf85ii (`textarea.first()`, nút regex
`.first()`, tenant trống); **B** selector đúng (aria-label `Dictionary JSON` /
`Collection JSON`, nút exact `Triển khai`/`Nhập`); **C** gần qf85ii nhất (tenant có
sẵn định nghĩa mẫu như tenant default, payload nguyên văn file qf85ii 14 type /
`donViTinh`, chỉ đổi `tenantId`); **race** fill ngay khi textarea xuất hiện, không
chờ 2.500 ms như `createModel` qf85ii, lặp 3 lần; cộng nhánh **payload sai**
`typeRef: "OrderLine[]"`.

### 1.2 Kết quả đo

| Nhánh | Nút `.first()`/exact trúng | Request lưu | API list sau | Kết luận |
|---|---|---|---|---|
| dict-A | "Triển khai" (duy nhất khớp) | `POST /api/data-dictionary/definitions` 200 | `gd0-dict-a@v1` | Lưu |
| master-A | **"Lưu tất cả tab chưa lưu (1)"** (icon chrome, trước nút "Nhập" trong DOM) | `POST /api/master-data/import?mode=replace` 200 | `gd0-master-a@v1` | Lưu qua save-all |
| dict-B / master-B | exact "Triển khai" / "Nhập" | 200 / 200 | thêm `gd0-dict-b@v1`, `gd0-master-b@v1` | Lưu |
| dict-C-qf | "Triển khai" | 200, body key `test-flowable-qf85ii`, 14 type | `[sample-dict@v1, test-flowable-qf85ii@v1]` | Lưu |
| master-C-qf | "Lưu tất cả tab chưa lưu (1)" | 200, body key `donViTinh`, 4 item | `[donViTinh@v1, loanTerms@v1]` | Lưu |
| race 1–3 | "Triển khai" | 200 ×3, giá trị textarea không bị ghi đè ở mọi mốc 200–1.200 ms | `gd0-race-1/2/3@v1` | Lưu, race không tái hiện |
| dict-invalid | "Triển khai" | **400** `DICTIONARY_DEFINITION_INVALID: Unknown type OrderLine[] referenced by field DonGD0.lines` | không thêm bản ghi | Không lưu, lỗi hiện trong UI |

pageerror = 0 toàn bộ. Giá trị textarea sau fill giữ nguyên sau 800 ms ở mọi nhánh
(không bị load bất đồng bộ ghi đè trên stack này; load xong trước khi fill xong).

Screenshot bằng chứng (`shots/`, object S3 trung gian đã xoá sau khi tải):

- [master-A-preclick.jpg](shots/master-A-preclick.jpg) — JSON đã dán, nút "Nhập"
  trong panel; nút save-all icon ở chrome là nút script qf85ii thực bấm.
- [dict-C-qf-postclick.jpg](shots/dict-C-qf-postclick.jpg) — payload qf85ii đã
  deploy, danh sách có `test-flowable-qf85ii v1 · 14 type`.
- [master-C-qf-postclick.jpg](shots/master-C-qf-postclick.jpg) — `donViTinh v1 ·
  4 item` sau import.
- [dict-invalid-postclick.jpg](shots/dict-invalid-postclick.jpg) — lỗi 400 hiện
  trong panel, editor giữ nguyên nội dung sai để sửa.

### 1.3 Finding phụ (quan sát)

1. **Panel không gắn model vừa tạo** (mức: chặn define-by-UI thân thiện, không chặn
   lưu): tạo model Dữ liệu gốc key X xong editor vẫn là JSON mẫu `loanTerms`;
   tạo model Từ điển xong editor là định nghĩa mẫu đang chọn. Người dùng bấm
   Triển khai/Nhập ngay sẽ lưu nội dung mẫu, không phải model của mình; key JSON
   lệch key model không cảnh báo. GĐ6 builder phải sửa điểm này, không chỉ "sửa gap
   theo retest" chung chung.
2. **Selector theo text dễ trúng save-all** (mức: fragility test + a11y): nút icon
   save-all có aria-label bắt đầu "Lưu tất cả…" đứng trước panel trong DOM. Kịch
   bản QA sau này phải dùng exact/aria-label; sản phẩm không cần đổi vì save-all
   hành xử đúng.
3. **Lỗi/thuật ngữ chưa Việt hoá hết** (mức: minor): tiêu đề panel "Dictionary" /
   "Master data", thông điệp lỗi tiếng Anh thô từ backend hiện nguyên văn. Thuộc
   nợ locale đã biết, ghi lại vì nằm ngay đường define-by-UI.
4. Script qf85ii thiếu assert sau lưu và screenshot trạng thái editor — cơ chế để
   một lần 400 thành "gap UI chưa phân biệt". Kịch bản nghiệm thu GĐ6 (§8) phải
   assert response + đọc lại sau lưu, như retest này.

### 1.4 Giới hạn bằng chứng

Stack retest là refactor (`6414c70` + frontend snapshot sync-tree), không phải main
`32044a2e` của qf85ii; dựng lại stack main cần máy/build riêng, ngoài phạm vi và
tài nguyên được giao. Vì vậy kết luận đúng mức là: **trên stack hiện tại editor
không có gap lưu; nguyên nhân lịch sử qf85ii suy luận từ cơ chế 400 + script mù,
không phải quan sát trực tiếp.** Nếu Toàn cần đóng nợ trên đúng main, cần một lượt
chạy lại script `retest2.mjs` trên build main — script đã sẵn, ước tính dưới 1 giờ
khi có stack.

## 2. Ngân sách quy mô D9 (đề xuất chốt)

Nguyên tắc: ngân sách là **cổng pilot** — không đạt thì không tuyên bố pilot ở quy
mô đó (kế hoạch §8.2), không tự động kết luận generic thất bại. Số neo vào tổ chức
pilot 200–2.000 người (wedge đã nghiên cứu), diễn đạt generic; miền nghiệm thu nào
cũng phải vừa trong cùng ngân sách. Ba mức: **pilot** (cổng), **benchmark GĐ0**
(10× pilot, để quyết lưu trữ), **trần governor** (vượt là từ chối rõ ràng, không
chạy chậm dần).

### 2.1 Khối lượng dữ liệu (mỗi tenant)

| Hạng mục | Pilot (cổng) | Benchmark GĐ0 | Trần governor / ghi chú |
|---|---|---|---|
| Loại bản ghi | ≤ 50 loại, ≤ 10 loại nóng | 50 loại, 1 loại nóng chiếm 50% | ≤ 200 loại/tenant |
| Trường/loại | ≤ 60, ≤ 5 trường indexed/unique | như pilot | ≤ 200 trường; trần chỉ mục biểu thức theo §3.2 |
| Bản ghi/loại nóng | 100.000 | 1.000.000 | — |
| Bản ghi/loại thường | 10.000 | 100.000 | tổng ≤ 2 triệu bản ghi/tenant ở pilot |
| Dòng con/bản ghi cha | p50 ≤ 5, p95 ≤ 50, cổng đo ở 200 | phân phối như pilot trên 1M cha | > 500 dòng: từ chối/chia lô, khai báo trước |
| Biến động (movement) | 1.000.000 | 10.000.000 | chỉ-ghi-thêm, đối soát theo §2.3 |
| Quan hệ tham chiếu | ≤ 5/bản ghi, tra ngược theo chỉ mục | như pilot | reference biểu thức sâu 1 cấp (§3.3) |
| Kích thước bản ghi | JSON ≤ 8 KiB điển hình | sinh dữ liệu 1–3 KiB/bản ghi | trần cứng khai báo, vượt trả lỗi rõ |
| Tăng trưởng | +20%/năm, giữ 3 năm trong ngân sách | — | hết ngân sách là quyết định vận hành, không sập ngầm |

Ước lượng lưu trữ pilot: 2 triệu bản ghi × 1–3 KiB ≈ 2–6 GiB dữ liệu + chỉ mục
30–60% + 1 triệu biến động ≈ 0,2 GiB — vừa một PostgreSQL đơn nút; benchmark 10×
≈ 20–60 GiB, vẫn một máy đo được. Đây là ước lượng suy luận để chọn máy đo, GĐ0
phải thay bằng số đo thật.

### 2.2 Đồng thời và thông lượng

| Hạng mục | Pilot (cổng) | Ghi chú |
|---|---|---|
| Người dùng đồng thời hoạt động | 50 (đọc+ghi), trong đó ≤ 10 đang ghi cùng lúc | tổ chức 2.000 người, đỉnh 2,5% hoạt động đồng thời |
| Hành động ghi | 2/giây bền vững, burst 10/giây trong 1 phút, không 5xx | 50 người × 1 hành động/30–60 giây ≈ 1–2/giây; burst là headroom 5–10× |
| Đọc danh sách/chi tiết | 20/giây bền vững | tỉ lệ đọc:ghi 10:1 |
| Tranh chấp cùng số dư/bản ghi | 50 luồng cùng đích: đúng đắn tuyệt đối (kế hoạch GĐ3), độ trễ không cổng | cổng là không âm/không mất cập nhật, không phải p95 |
| Nhập Excel | 10.000 dòng/lô < 2 phút, báo lỗi từng dòng, chạy lại không nhân đôi | khớp nghiệm thu GĐ6 |
| Xuất | 50.000 dòng < 60 giây, stream, đúng tổng | khớp §8.2 |

### 2.3 Độ trễ p95 (phía server, không gồm mạng khách)

| Thao tác | p95 cổng | Điều kiện đo |
|---|---|---|
| Danh sách lọc + sắp xếp + phân trang 50 dòng, có chỉ mục khai báo | < 300 ms ở benchmark 1M bản ghi; < 1 giây cảm nhận người dùng ở pilot | khớp cổng GĐ1; lọc không chỉ mục không thuộc cổng |
| Mở chi tiết bản ghi 200 dòng con + rollup | < 500 ms | |
| Hành động 5 bước / 200 dòng con (gồm biến động + outbox) | < 1 giây; burst 10/giây p95 < 2 giây | §8.2 đề xuất 2 giây — siết 1 giây ở tải thường |
| Tổng hợp dòng con trong biểu thức (200 dòng) | < 200 ms, khớp browser/server lệch 0 | cổng GĐ1 |
| Gợi ý/autocomplete theo tiền tố | < 200 ms | |
| Đối soát 1 triệu biến động | < 5 phút, không khoá thao tác thường | §8.2 |
| Publish định nghĩa + tạo chỉ mục biểu thức | bất đồng bộ, có trạng thái; không chặn ghi thường | dữ liệu bẩn không chặn mọi ghi (§3.2) |

### 2.4 Cấu hình máy tham chiếu và cách đo

- Máy đo benchmark: 8 vCPU / 32 GiB (cỡ EC2 đang dùng), PostgreSQL thật cùng máy
  hoặc máy tương đương; ghi rõ CPU/RAM/đĩa/build/cấu hình PG trong biên bản.
  Pilot vận hành giả định 4 vCPU / 16 GiB cho ứng dụng + DB đơn nút — **chưa đo**,
  GĐ0/GĐ1 phải xác nhận hoặc sửa; HA không nằm trong ngân sách này (P0 riêng).
- Dữ liệu hạt giống cố định, phân phối lệch (1 tenant/loại/status chiếm đa số),
  gồm dữ liệu bẩn cho ca tạo chỉ mục; đo p50/p95/p99, lặp 3 lấy lần xấu nhất,
  tách lạnh/ấm cache; truy vấn cổng viết trước (lọc+sắp xếp+trang, join dòng,
  aggregate báo cáo, ghi đồng thời, đổi định nghĩa).
- Quy tắc quyết định lưu trữ viết trước: JSONB bảng chung giữ nếu p95 truy vấn
  cổng ≤ 1,5× bảng vật lý **và** dưới ngưỡng §2.3; vượt một trong hai thì
  promotion trường nóng/bảng vật lý cho loại đó, không tranh luận khẩu vị.

### 2.5 Ngoài ngân sách (không hứa)

Sharding đa vùng, > 500 dòng con/bản ghi trong một hành động, quét BI toàn bảng
không chỉ mục, full-text trên hàng triệu bản ghi, đa tenant ồn ào cùng máy vượt
tổng §2.1, độ trễ mạng khách. Vượt các trần này là quyết định sản phẩm riêng.

### 2.6 Cần Toàn chốt (D9)

1. Pilot 50 đồng thời / 100.000 bản ghi loại nóng / 200 dòng con có đúng cỡ khách
   đầu tiên không, hay nhỏ/lớn hơn một bậc?
2. Giữ dữ liệu 3 năm trong ngân sách, hay archive sớm hơn?
3. Máy pilot đơn nút 4 vCPU/16 GiB làm mốc chi phí, HA để P0 — đồng ý không?
4. Ngưỡng quyết định JSONB 1,5× ở §2.4 có chấp nhận làm cổng giết GĐ0 không?

D8 (wedge + người thiết kế thật) không thuộc phần QA này; ngân sách trên giả định
wedge vừa trong cỡ tổ chức 200–2.000 người — wedge khác cỡ thì sửa số trước GĐ2.

## 3. Trạng thái và dư lượng

- Đã xong: retest editor 4 nhánh + payload sai, screenshot/request evidence,
  đề xuất D9. Không sửa code, không push.
- Dư lượng: 3 tenant `gd0-editor-*` + workspace/app/model trong H2 in-memory của
  container `uigate-backend` (mất khi restart); thư mục `/root/gd0-editor` trên EC2
  (script + shots); object S3 trung gian đã xoá. Stack sau test vẫn khỏe
  (backend/frontend 200); load máy tăng do đội khác (container `gd0-storage-pg`
  xuất hiện) — không can thiệp.
- Carry-over: chạy lại trên build main nếu cần đóng nợ lịch sử (§1.4); finding
  panel-không-gắn-model chuyển GĐ6 builder; số D9 chờ Toàn chốt.
