# Spike xyflow (@xyflow/react) — canvas BPMN/CMMN không watermark

Ngày: 2026-12-16. Thư mục: `canvas-spike/xyflow/` (riêng, không đụng dev/docs chung, không push).
Stack: Vite 6.4.6 + React 19.3.1 + antd 6.7.4 + @xyflow/react 12.12.1 + bpmn-moddle 9.0.4 + cmmn-moddle 5.0.0.
Chạy lại: `npm i && npm run dev` (port 5211), `npm test` (round-trip), `node shot.mjs`, `node interact.mjs` (cần dev server).
Thời gian làm spike: ~5 phút wall-clock từ scaffold tới evidence (gồm `npm install` 48s), theo timestamp máy.

## Kết luận: GO (ứng viên mạnh nhất phía React/antd)

xyflow + moddle giải đúng bài toán: canvas React-native hợp antd, XML/extension/DI do moddle lo,
không watermark bắt buộc. Cái phải tự xây là notation shape, rules, properties, routing —
đúng phần vốn phải tự xây theo chuẩn UI Orchestrate Studio. So với bpmn-js: mất palette/context-pad/
rules có sẵn, đổi lại sạch license và khớp React/antd.

## PASS / FAIL

| Hạng mục | Kết quả | Bằng chứng |
|---|---|---|
| BPMN start → user task (formKey/slaKey/assignee) → exclusive gateway (condition + default) → service task (sr:reference) → end | PASS | `evidence/bpmn.png`, `evidence/bpmn-export.xml` |
| Boundary timer gắn trên user task (kéo task thì đi theo, xuất `attachedToRef` + `timeDuration PT4H`) | PASS | ảnh + XML + test |
| Palette bấm thêm + kéo-thả vào canvas | PASS | `evidence/interact-check.json` (7→8 node); kéo-thả dùng `screenToFlowPosition`, chưa automate drag HTML5 |
| Kéo nối edge hợp lệ / chặn edge không hợp lệ (end→start, vào start, trùng) | PASS | interact: edges 6→7 hợp lệ, không hợp lệ giữ 7 |
| Chọn node/edge sửa properties antd (assignee, formKey, slaKey, serviceKey, timer, condition, standardEvent) | PASS | ảnh properties panel |
| Xuất BPMN XML qua bpmn-moddle kèm DI + extension `sr:reference`, `flowable:assignee` | PASS | `evidence/bpmn-export.xml` |
| Nhập lại round-trip không mất extension/DI (XML lần 2 == lần 1) | PASS | `npm test` 43 PASS/0 FAIL; browser round-trip `ok:true, warnings:0` |
| CMMN stage chứa human task + user event listener, sentry/entry criterion | PASS | `evidence/cmmn.png`, `evidence/cmmn-export.xml` |
| Xuất/nhập CMMN XML qua cmmn-moddle kèm DI, round-trip ổn định | PASS | test + browser `ok:true, warnings:0` |
| moddle parse validate BPMN + CMMN | PASS | 0 warning cả hai |
| Browser 0 pageerror/console error | PASS | `evidence/browser-check.json` |
| Không watermark/attribution trên canvas | PASS | `.react-flow__attribution` = `none` khi `proOptions.hideAttribution` |
| Deploy/start thật Flowable OSS 8.0.0 | **BLOCKED** | máy spike không có Java (`java: command not found`), không có `~/.m2` Flowable; RAM trống ~333MB nên không cài JDK+engine trong spike này. Cần chạy lại trên máy Olivia/CI: deploy `evidence/bpmn-export.xml` (process `loanProcess`, start với `approved=false` để không chạm service task chưa có implementation) và `evidence/cmmn-export.xml` (case `loanCase`) |
| Undo | PASS một phần | snapshot stack tự viết (~10 dòng), undo thêm node đã verify; chưa có redo, chưa snapshot khi kéo node/sửa properties |

## Số đo

| Chỉ số | Giá trị |
|---|---|
| Bundle app (React+antd tree-shaken+xyflow+2 moddle+code spike) | JS 1.000 KB, **gzip 315 KB**; CSS gzip 3,5 KB |
| @xyflow/react riêng (esbuild minify) | 211 KB, **gzip 68,5 KB** (so bpmn-js gzip 170 KB, cmmn-js 118 KB — spike trước) |
| bpmn-moddle / cmmn-moddle riêng | gzip 16,3 KB / 13,0 KB |
| LOC code spike | App.jsx 234, bpmnXml.js 145, cmmnXml.js 133, sample.js 41, index.css 39 → **592 dòng** (+80 test) |
| Test | `npm test` **43 PASS / 0 FAIL**; interact PASS; browser-check 0 error |

Lưu ý bundle: 315 KB gzip là cả app gồm antd; phần canvas+XML (xyflow+2 moddle) ≈ 98 KB gzip,
nhẹ hơn riêng bpmn-js (170 KB) và nhẹ hơn nhiều cặp bpmn-js+cmmn-js (288 KB) mà còn chưa tính React/antd.
Code-split theo tab BPMN/CMMN sẽ giảm thêm.

## License

- @xyflow/react, bpmn-moddle, cmmn-moddle: đều **MIT** (kiểm tra `package.json` trong node_modules).
- Attribution xyflow: README/type ghi "If you hide the attribution, please support our work by
  subscribing to React Flow Pro" — là **kỳ vọng hỗ trợ, không phải điều kiện pháp lý** của MIT;
  `proOptions={{hideAttribution:true}}` ẩn được và spike đã verify DOM không còn attribution.
  Quyết định có chủ đích khi thương mại hoá: giữ attribution, đăng ký Pro, hoặc ghi nhận khác.
  Khác hẳn bpmn-js: watermark là điều khoản license, gỡ/che là vi phạm.

## Độ khó các phần khó (đánh giá từ spike)

| Phần | Độ khó | Nhận xét |
|---|---|---|
| Container (CMMN stage, subprocess) | Thấp–trung bình | `parentId` có sẵn: node con kéo theo cha, toạ độ tương đối; adapter cộng toạ độ cha khi xuất DI. Chưa thử resize container (`NodeResizer` có sẵn), kéo node ra/vào container, container lồng nhau sâu |
| Boundary event | Trung bình | Dùng `parentId` như node con bám mép task chạy được ngay. Tự lo: snap vào 4 cạnh, cấm kéo rời host, nhiều boundary trên một task, edge ra từ boundary. Không hack sâu |
| Pool/lane | Trung bình–cao | Chưa làm trong spike. Dự kiến pool = container node, lane = container con; khó ở resize đồng bộ lane, message flow xuyên pool, DI `BPMNShape isHorizontal` + participant. xyflow không có khái niệm này, toàn bộ semantics tự xây |
| Subprocess (expanded/collapsed) | Trung bình | Container như stage; collapsed cần drill-down/ẩn node con tự quản lý |
| Undo/redo | Trung bình | xyflow không có command stack. Snapshot JSON đơn giản nhưng tốn bộ nhớ với graph lớn và không gộp transaction kéo node; bản thật nên làm command-based hoặc snapshot có debounce + giới hạn |
| Edge routing/waypoint | Trung bình–cao | Chỉ có bezier/smoothstep/step; không có orthogonal routing tránh node, không sửa waypoint như BPMN DI. Muốn đẹp như bpmn-js phải tự viết custom edge + lưu waypoint vào DI (adapter hiện xuất waypoint 2 điểm thẳng) |
| Rules/validation | Trung bình | `isValidConnection` đủ cho rule nối; validate toàn graph (start/end, gateway default, boundary host) tự viết |
| Copy/paste, multi-select | Thấp–trung bình | Multi-select có sẵn; copy/paste tự viết trên selection |
| Minimap/zoom/pan | Thấp | Có sẵn, đã bật trong spike |

## Điểm trừ / rủi ro

1. **cmmn-moddle bảo trì yếu**: bản mới nhất 5.0.0 dùng callback API cũ (bpmn-moddle 9 đã Promise),
   ESM thiếu đuôi `.js` + import JSON không attribute → Vite resolve được nhưng Node thuần chạy
   trực tiếp thì lỗi `ERR_MODULE_NOT_FOUND` (test phải bundle qua esbuild). Dùng được, nhưng nên
   tính phương án fork/vendor descriptor CMMN hoặc tự serialize nếu upstream đứng yên.
2. Notation, palette, context pad, properties, rules, routing đều tự xây — ước editor BPMN dùng
   được trên xyflow cao hơn bpmn-js (spike trước ước 6–10 tuần-người với bpmn-js; xyflow thêm
   phần notation/routing/rules, bù lại không tốn công đấu UX antd/watermark). CMMN trên cùng canvas
   là điểm cộng lớn vì cmmn-js đã chết.
3. Deploy/start Flowable chưa verify trong spike này (BLOCKED ở trên) — XML theo moddle chuẩn
   BPMN 2.0/CMMN 1.1 + `flowable:assignee`, rủi ro thấp nhưng chưa phải bằng chứng chạy thật.

## Evidence

- `evidence/bpmn.png`, `evidence/cmmn.png` — canvas + properties + toast round-trip, không attribution
- `evidence/bpmn-export.xml`, `evidence/cmmn-export.xml` — XML xuất từ graph mẫu
- `evidence/browser-check.json` — 0 error, round-trip ok, attribution none, số node/edge
- `evidence/interact-check.json` — palette add, undo, connect hợp lệ/không hợp lệ
- Server dev đã dừng sau spike (port 5211 đóng, đã kiểm tra).
