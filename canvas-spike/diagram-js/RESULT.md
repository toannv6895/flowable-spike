# Spike canvas diagram-js (không watermark) — 2026-12-16

Thời gian: bắt đầu 10:09, xong đo đạc 10:17 (Asia/Ho_Chi_Minh), ~8 phút wall-clock
(không tính thời gian viết báo cáo này). Thư mục riêng `canvas-spike/diagram-js/`,
không push, không sửa dev/docs chung. Chạy lại: `npm i && npm run dev` (port 5211),
`node roundtrip.mjs`, `node shot.mjs` (cần dev server), deploy test xem cuối file.

Stack: Vite 6.4.6 + React 19.3.1 + antd 6.7.4 + diagram-js 15.30.1 +
bpmn-moddle 10.4.0 + cmmn-moddle 5.0.0 (schema) trên moddle 8.2.1/moddle-xml 13.0.0.

## Kết luận ngắn

diagram-js cho sẵn đúng phần khó của canvas (command stack/undo, move, connect,
create/palette-drag, context pad, attach boundary, container parent/children,
selection, zoom/pan, resize) — phần tự viết là renderer + rules + palette/context-pad
provider + lớp XML moddle. BPMN và CMMN dùng chung một editor, chỉ khác
renderer/rules/XML mapping. Deploy + start thật trên Flowable OSS 8.0.0 PASS cả hai.
Không watermark ở bất kỳ tầng nào.

## Tiêu chí PASS/FAIL

| Tiêu chí | Kết quả | Bằng chứng |
|---|---|---|
| BPMN start/userTask(formKey,slaKey,assignee)/gateway condition/serviceTask sr:reference/boundary timer/end | PASS | evidence/bpmn.png, bpmn-browser-export.xml |
| Palette bấm thêm + kéo-thả thêm | PASS | shot.mjs: palette click add, palette drag-drop add |
| Kéo nối edge (context pad drag) + rule chặn nối sai/trùng | PASS | shot.mjs drag-connect; rules trong src/diagram.js |
| Kéo di chuyển shape | PASS | shot.mjs drag-move 90→130 |
| Chọn node sửa properties bằng antd, export phản ánh | PASS | shot.mjs formKey edit → XML chứa giá trị mới |
| Undo/redo | PASS (shape/connection/move) | shot.mjs; sửa properties chưa qua command stack (xem dưới) |
| Xuất XML bpmn-moddle kèm DI + extension, nhập lại không mất | PASS 12/12 | roundtrip.mjs (node) + import trong browser |
| CMMN stage chứa human task + user event listener + sentry/entry criteria, XML cmmn-moddle kèm DI | PASS | evidence/cmmn.png, cmmn-browser-export.xml |
| Deploy/start thật Flowable OSS 8.0.0 | PASS 7/7 | deploy-test/ (engine in-memory, không phải backend app) |
| Browser evidence, 0 pageerror | PASS | evidence/bpmn.png + cmmn.png, shot.mjs 21/21 |
| License MIT, không watermark | PASS | đọc LICENSE trong node_modules (bảng dưới) |

Deploy thật chi tiết: BPMN deploy + start `loanProcess`, task `formTask` active,
assignee `olivia` (từ `flowable:assignee`), boundary timer tạo đúng 1 timer job.
CMMN deploy + start case `loanCase`: stage active, humanTask `available`
(entry criteria chưa thỏa), trigger user event listener → humanTask `active`,
task tạo với assignee `olivia`. Hai lỗi thật bị engine bắt và đã sửa trong spike:
(1) exclusive gateway chỉ 1 outgoing không được có condition → thêm nhánh `no`;
(2) XSD CMMN của Flowable bắt `CMMNLabel` trong mọi `CMMNShape` → exporter tự thêm.
Backend app của repo không chạy sẵn và không khởi động lại theo quy ước RAM;
thay bằng Flowable engine 8.0.0 nhúng in-memory (H2) trong `deploy-test/`
(nằm ngoài src chính, chỉ pom.xml + Main.java 61 LOC).

## Số đo

| Đo | Giá trị |
|---|---|
| Bundle toàn app (React+antd+canvas+moddle, vite build) | JS 775 KB min / **241 KB gzip**, CSS 24 KB / 4,8 KB gzip |
| Riêng canvas+moddle+renderer/XML của spike (esbuild, không React/antd) | 240 KB min / **68 KB gzip** |
| Riêng React+antd (để đối chiếu) | 509 KB min / 166 KB gzip |
| LOC src tự viết | **855** (diagram.js 324, xml.js 298, main.jsx 99, model.js 94, cmmnModdle.js 24, styles.css 16) |
| LOC test/evidence script | shot.mjs 140, roundtrip.mjs 39, Main.java 61 |
| LOC vendored | 1.883 (4 file schema JSON của cmmn-moddle copy thành .js, xem rủi ro) |

So với spike trước: bpmn-js một mình 170 KB gzip, cmmn-js 118 KB gzip (cả hai có
watermark). diagram-js + cả hai moddle + renderer/rules/XML tự viết: 68 KB gzip.

## License (đọc LICENSE trong node_modules, grep watermark/logo/powered-by)

| Package | Version | License | Watermark |
|---|---|---|---|
| diagram-js | 15.30.1 | MIT (Camunda) | Không có điều khoản |
| bpmn-moddle | 10.4.0 | MIT | Không |
| cmmn-moddle | 5.0.0 | MIT | Không |
| moddle / moddle-xml | 8.2.1 / 13.0.0 | MIT | Không |
| tiny-svg | 4.1.4 | MIT | Không |
| antd / react | 6.7.4 / 19.3.1 | MIT | Không |

DOM sau render cũng không có phần tử powered-by/logo (shot.mjs kiểm tra).

## Độ khó các phần còn lại (ước từ spike này)

- **Boundary event: dễ.** `attach-support` có sẵn: rule `shape.attach` 3 dòng,
  host/attachers tự đồng bộ khi kéo, kéo host thì boundary đi theo. Phần tự làm:
  palette-click gắn vào task đang chọn (~6 dòng) và snap vị trí trên viền cho đẹp.
- **Container (stage/subprocess): dễ–trung bình.** parent/children, kéo container
  con đi theo, resize module có sẵn (đã bật cho stage). Tự viết: rule thả-vào,
  auto-resize container theo con, subprocess = cùng pattern + boundary + DI mapping.
- **Undo/redo: dễ cho hình học, trung bình cho properties.** Command stack native
  phủ create/move/connect/attach/delete/resize. Sửa properties trong spike này
  mutate trực tiếp, chưa undo được — cần custom command handler (~30–50 LOC) dùng
  chung cho mọi field, kể cả label.
- **Pool/lane: khó nhất, không có sẵn gì.** Lane là container ngang cần resize
  constraint (lane kề nhau, tổng chiều cao pool), move rule (không kéo node ra
  khỏi lane tuỳ tiện), renderer participant, mapping moddle
  Collaboration/Participant/LaneSet + DI. Ước 1–2 tuần-người riêng phần này.
- **Routing edge: trung bình.** Mặc định đường thẳng 2 điểm (thấy rõ ở CMMN,
  đường dashed xuyên shape). diagram-js có bendpoints module chưa bật;
  orthogonal routing kiểu bpmn-js phải tự viết layouter.
- **Copy/paste, lasso, align/distribute, search, keyboard:** module có sẵn trong
  diagram-js, chưa bật trong spike — chi phí tích hợp thấp, chủ yếu là wiring.
- **Validation:** rules mới chặn nối sai cơ bản. Lỗi gateway-condition ở trên cho
  thấy cần lớp validate riêng trước deploy (Flowable validation set là chuẩn tham chiếu).

## Rủi ro / điểm trừ thật

1. **cmmn-moddle 5.0.0 đóng gói ESM hỏng**: entry extensionless + nested moddle cũ,
   Node 24 không import được (Vite resolve được). Spike phải vendor 4 file schema
   (1.883 LOC JSON, MIT) + wrapper 24 LOC trên moddle/moddle-xml hiện hành.
   bpmn-moddle 10.4.0 thì sạch, import trực tiếp. Đây là chi phí bảo trì thật của
   đường CMMN, nhưng nhỏ và cô lập.
2. API diagram-js cấp thấp, tài liệu mỏng: phải đọc source trong node_modules để
   biết semantics của rule (`shape.attach` trả `'attach'`, `connection.create` trả
   attrs object...). Spike này tốn phần lớn thời gian ở việc đó + schema moddle
   (onParts/planItemDefinitions/CMMNDI khác dự đoán ban đầu).
3. Renderer, icon palette, label wrapping, context pad entries đều tự viết —
   đó là 324 LOC diagram.js cho 10 loại shape; editor đầy đủ (30+ loại BPMN,
   15+ CMMN) sẽ nhân phần này lên, dù pattern lặp lại được.
4. Properties panel antd tích hợp dễ (selection.changed), nhưng mỗi loại element
   cần schema field riêng — việc này đằng nào cũng phải làm với bất kỳ canvas nào.

## File chính

- `src/diagram.js` — renderer + rules + palette/context-pad + createEditor (dùng chung BPMN/CMMN)
- `src/xml.js` — graph ↔ XML qua bpmn-moddle/cmmn-moddle, extension sr:/flowable:, DI
- `src/model.js` — type registry, schema extension, graph mẫu
- `src/main.jsx` — React + antd properties panel, toolbar export/import/undo/redo
- `roundtrip.mjs`, `shot.mjs`, `deploy-test/` — kiểm chứng node/browser/Flowable thật
- `evidence/` — bpmn.png, cmmn.png, XML export + roundtrip
