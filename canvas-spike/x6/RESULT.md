# Spike canvas AntV X6 (không watermark) — 2026-12-16

Thư mục riêng `canvas-spike/x6/`, không đụng canvas khác, không push, không sửa dev/docs chung.
Stack: Vite 6 + React 19.3.1 + antd 6.7.4 + `@antv/x6` 3.1.8 + `bpmn-moddle` 10.4.0 + `cmmn-moddle` 5.0.0.
Chạy: `npm i && npm run dev` (port 5201) · test XML: `npm run test:xml` · evidence: `node shot.mjs` (cần dev server).
Thời gian: ~7 phút wall từ lúc scaffold đến evidence cuối (đã gồm npm install 39s, 2 lần build ~20s/lần, 4 vòng browser test); không tính thời gian đọc 2 tài liệu nền.

## Kết luận ngắn

**X6 dùng được làm canvas BPMN/CMMN không watermark, cùng lớp moddle.** Toàn bộ bài toán chung PASS trong browser thật + test Node. Nhưng X6 chỉ là graph editor: notation, rules, properties, XML mapping đều tự xây (472 LOC cho spike tối thiểu này). Bundle canvas+moddle ~205 KB gzip, **không nhẹ hơn bpmn-js (170 KB)** — lợi ích là license sạch + dùng chung BPMN/CMMN + hợp hệ Ant, không phải bundle.

## PASS / FAIL

| Hạng mục | Kết quả | Bằng chứng |
|---|---|---|
| BPMN seed: start → user task (formKey/slaKey/assignee) → exclusive GW (condition) → service task (`sr:reference`) → end + boundary timer trên user task | PASS | `evidence/bpmn.png`, 6 node / 6 edge |
| Palette bấm thêm + kéo-thả (Dnd plugin) | PASS | node 6→7 cả hai cách, `evidence/browser-results.json` |
| Kéo nối edge từ port (validate: không vào start, không ra từ end, không self-loop) | PASS | edge 6→7 bằng mouse drag thật |
| Chọn node/edge sửa properties bằng antd Form | PASS | sửa formKey → XML chứa giá trị mới |
| Xuất BPMN XML qua bpmn-moddle + DI + extension (`sr:reference`, `flowable:assignee/delegateExpression`, `attachedToRef`, timer PT4H, condition) | PASS | `evidence/bpmn-export.xml` 4.835 byte, parse warnings=0 |
| Nhập lại round-trip không mất extension/DI/condition/boundary-parent | PASS | 33/33 check `npm run test:xml` + nút round-trip trong UI `warnings=0 extension-kept=true` |
| CMMN tối thiểu: stage chứa human task + user event listener, sentry/entry criteria (`entryCriterion sentryRef`, `planItemOnPart sourceRef + occur`) | PASS | `evidence/cmmn.png`, `evidence/cmmn-export.xml` 1.959 byte, round-trip PASS |
| Undo/redo (History plugin): thêm node, kéo-thả, nối edge | PASS | count quay về seed sau undo, cả BPMN/CMMN |
| Copy/paste, snapline, rubberband selection, zoom Ctrl+wheel, pan Alt+drag, Delete | Có gắn plugin/phím, chưa test tự động | code `src/main.jsx` |
| Watermark | PASS — không có | 0 link bpmn.io/antv trong DOM; license MIT thuần (xem dưới) |
| Pageerror | PASS — 0 | cả 2 tab, gồm console error |
| Deploy/start thật Flowable OSS 8.0.0 | **BLOCKED** | máy sandbox không có Java (`java: NOT FOUND`), port 8080 không chạy; jar có ở `flowable-spike-dev/target/` nhưng không có JRE để chạy. Thay thế: moddle parse validate warnings=0 cả BPMN lẫn CMMN. Cần Olivia/CI chạy deploy thật với `evidence/bpmn-export.xml` + `cmmn-export.xml` |
| Pool/lane, subprocess | Chưa làm (đánh giá độ khó dưới) | — |

## Số đo

| Chỉ số | Giá trị |
|---|---|
| Bundle toàn app (React+antd+X6+moddle) | 1.459 KB min / **442 KB gzip**, 1 chunk |
| Riêng `@antv/x6` + 6 plugin dùng (Selection/History/Snapline/Keyboard/Clipboard/Dnd), esbuild minify | 596 KB / **173 KB gzip** |
| Riêng lớp moddle (bpmn+cmmn+model.js) | 125 KB / **32 KB gzip** |
| So sánh | bpmn-js 170 KB gzip (đã gồm notation/rules/palette); X6+moddle ~205 KB mà notation vẫn tự xây. Phần còn lại của 442 KB là React+antd (đã có sẵn trong app chính) |
| LOC | `src/main.jsx` 229 + `src/model.js` 243 = **472**; test+evidence script 120 |
| License | X6 3.1.8 MIT (Alipay, không điều khoản watermark), bpmn-moddle MIT, cmmn-moddle MIT, antd/React MIT |
| Bảo trì | X6 v3 plugin đã gộp vào core (không còn package `@antv/x6-plugin-*` v2); cmmn-moddle 5.0.0 cũ (xem cạm bẫy) |

## Độ khó các phần khó

- **Container (stage/subprocess)**: DỄ–TRUNG BÌNH. Embedding có sẵn: `addChild` + `findParent` tự viết rule (stage chứa plan item). Kéo stage con đi theo. Chưa có: resize stage (plugin Transform có sẵn trong core, chưa gắn), restrict con không ra khỏi stage, auto-expand.
- **Boundary event**: TRUNG BÌNH, mới đạt một nửa. Gắn parent vào user task + `attachedToRef` round-trip PASS, kéo task thì boundary đi theo. **Chưa có snap-to-border**: boundary nằm tự do trong/trên task, không bị ép dính chu vi, không tự tính lại vị trí khi resize task — phần này tự viết geometry.
- **Pool/lane**: TRUNG BÌNH–KHÓ (chưa làm). Pool = container, lane = container lồng nhau — embedding lồng được, nhưng resize lane đồng bộ chiều cao pool, kéo node qua lane đổi lane, label dọc, message flow giữa pool đều tự viết. X6 không có khái niệm lane.
- **Subprocess**: như container ở canvas; khó nằm ở model/XML (flowElements lồng, DI plane riêng cho expanded subprocess) — moddle hỗ trợ, mapping tự viết thêm.
- **Undo/redo**: DỄ nhờ History plugin, nhưng 2 cạm bẫy đã gặp thật: (1) load seed/round-trip bị ghi vào history → undo đầu tiên xoá edge của seed, phải `graph.cleanHistory()` sau load; (2) chưa verify undo cho sửa properties qua `setData` (add/connect/drag thì PASS).
- **Tích hợp React imperative**: TRUNG BÌNH. Graph sống trong `useEffect` + ref, dispose khi unmount; selection event → `setState` + `form.setFieldsValue` cho antd panel chạy tốt, panel nằm ngoài canvas nên không xung đột. Node render bằng SVG attrs/markup của X6, **không phải React component** (muốn component phải thêm `@antv/x6-react-shape`, chưa thử) — icon/badge phức tạp trên node sẽ là markup SVG tự chế. Chưa test React StrictMode double-mount.
- **Palette**: antd button tự làm + Dnd plugin; phải tự thêm ngưỡng kéo 6px để phân biệt click-thêm vs drag-thả (Dnd nuốt click). X6 có plugin Stencil sẵn nhưng là UI riêng, không hợp chuẩn icon gọn/antd hiện tại nên không dùng.
- **Routing/DI**: edge orth-router có sẵn, nhưng DI waypoint xuất ra chỉ là center→center thẳng, chưa lấy điểm gãy thật của router; import bỏ qua DI của edge. Muốn DI đẹp phải tự trích vertices.

## Cạm bẫy thư viện (gặp thật khi spike)

1. `cmmn-moddle@5` là gói cũ: API callback (chưa Promise như bpmn-moddle 10), import ESM extensionless (`./lib/simple`) khiến **Node không import trực tiếp được** — phải bundle qua Vite (`ssr.noExternal`) mới chạy test Node; kéo theo `moddle@4` lồng riêng cạnh `moddle@8` của bpmn-moddle. Namespace `dc` nó xuất là `http://www.omg.org/spec/CMMN/20151109/DC` (khác `DD/20100524/DC` của bpmn-moddle) — Flowable có chấp nhận không thì chưa verify được vì deploy BLOCKED.
2. `bpmn-moddle@10` đổi export: `import { BpmnModdle }`, không còn default.
3. X6 v3 đổi API so với tài liệu v2 còn phổ biến: `addCell(array)` thay `addCells`, plugin import thẳng từ `@antv/x6`. Tài liệu/cộng đồng thiên tiếng Trung — tra API phải đọc `.d.ts` trong node_modules.
4. CMMN export trong spike chỉ hỗ trợ đúng 1 stage + 1 human task + 1 listener + 1 sentry (lấy phần tử đầu tiên); tổng quát hoá là việc của bản thật. Tương tự BPMN chưa có pool/subprocess/association/text annotation.

## Ước lượng nếu chọn X6

So với mốc cũ (bpmn-js GO có điều kiện watermark, editor dùng được 6–10 tuần-người; CMMN tự xây 8–14): X6 dùng chung một canvas + một lớp moddle cho cả BPMN/CMMN, plugin selection/history/dnd/snapline có sẵn nên phần canvas rẻ hơn tự xây SVG từ số 0, nhưng notation/rules/properties/validate/pool-lane/boundary-snap vẫn tự xây toàn bộ. Ước thô: BPMN editor dùng được ~8–12 tuần-người, CMMN thêm ~4–7 tuần-người trên cùng nền (rẻ hơn ước tự xây riêng vì dùng chung). Đổi lại: không watermark, license MIT sạch, không phụ thuộc thư viện chết như cmmn-js.
