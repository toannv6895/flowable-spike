# Spike canvas không watermark: diagram-js vs xyflow vs AntV X6 — 2026-12-16

Branch `spike-bpmn-cmmn-dmn`. Ba spike song song trong `canvas-spike/{diagram-js,xyflow,x6}/`,
cùng bài toán, cùng lớp XML bpmn-moddle/cmmn-moddle (MIT), React 19 + antd properties panel.
Evidence PNG local trong từng thư mục `evidence/` (snapshot không push binary).

Bài toán chung: BPMN start → user task (formKey/slaKey/assignee) → exclusive gateway
condition → service task `sr:reference` → end, boundary timer PT4H trên user task;
palette, kéo nối, properties antd, round-trip XML qua moddle kèm DI + extension.
CMMN: stage chứa human task + user event listener, sentry/entry criterion, xuất XML qua cmmn-moddle.

## Kết quả

| Tiêu chí | diagram-js 15.30.1 | xyflow 12.12.1 | AntV X6 3.1.8 |
|---|---|---|---|
| License | MIT thuần, không watermark | MIT, attribution là kỳ vọng hỗ trợ, ẩn được hợp lệ | MIT thuần, không watermark |
| Bundle canvas+moddle gzip | **68 KB** | ~98 KB (xyflow 68,5) | ~205 KB |
| Toàn app gzip (React+antd) | 241 KB | 315 KB | 442 KB |
| LOC spike tự viết | 855 | 592 | 472 |
| Thời gian spike | ~8 phút | ~5 phút | ~7 phút |
| Palette/kéo nối/properties | PASS | PASS | PASS |
| Round-trip XML extension+DI | PASS 12/12 | PASS byte-for-byte | PASS 33/33 check |
| Browser | 21/21 PASS, 0 pageerror | PASS, 0 pageerror | PASS, 0 pageerror |
| Deploy/start Flowable OSS 8.0.0 | **PASS BPMN+CMMN** | FAIL* | BPMN PASS, CMMN FAIL* |

\* Deploy kiểm chứng lại bằng harness engine in-memory cho cả ba XML export:
diagram-js PASS cả hai; xyflow BPMN thiếu `delegateExpression` trên service task
(Flowable validation bắt) và CMMN thiếu `CMMNLabel` trong `CMMNShape` (XSD bắt);
X6 BPMN PASS, CMMN thiếu `CMMNLabel`. Đây là thiếu sót exporter sửa được
(thêm delegateExpression mặc định + CMMNLabel), không phải giới hạn canvas —
diagram-js spike đã gặp và sửa đúng hai lỗi này. Bài học: cần lớp validate
trước deploy, moddle parse 0 warning chưa đủ.

## Độ khó phần còn lại

| Phần | diagram-js | xyflow | X6 |
|---|---|---|---|
| Boundary event | Dễ, attach-support native | TB, parentId + snap tự lo | TB, chưa snap-to-border |
| Container stage/subprocess | Dễ–TB, parent/children+resize sẵn | Thấp–TB, parentId sẵn | Dễ–TB, embedding sẵn |
| Pool/lane | Khó, tự xây 1–2 tuần-người | TB–cao, semantics tự xây | TB–khó, resize sync tự viết |
| Undo/redo | Native hình học; properties cần custom command | Tự viết snapshot/command | History sẵn, cần clean sau load |
| Edge routing | Tự viết orthogonal | Bezier/smoothstep, waypoint TB–cao | Router sẵn một phần |
| React/antd | Selection event, panel ngoài canvas | **React-native tốt nhất** | Imperative useEffect/ref, node SVG attrs |
| Tài liệu/API | Cấp thấp, mỏng, đọc source | Tốt, cộng đồng lớn | Tài liệu thiên TQ, v3 khác v2 |

Chung cả ba: cmmn-moddle 5.0.0 đóng gói ESM hỏng, bảo trì yếu — nên vendor
schema (MIT) + wrapper trên moddle/moddle-xml hiện hành như diagram-js spike đã làm.
Notation/palette/rules/properties/validation đều tự xây; moddle lo XML/extension.

## Kết luận: chọn diagram-js

Lý do: semantics BPMN/CMMN gần nhất (attach boundary, container, context pad,
command stack native), bundle nhẹ nhất (68 KB gzip, bằng 40% bpmn-js), một canvas
cho cả BPMN lẫn CMMN, license MIT sạch. Điểm trừ API cấp thấp/tài liệu mỏng và
LOC renderer cao hơn, nhưng pattern lặp lại được cho 30+ loại shape.
xyflow là lựa chọn thứ hai nếu ưu tiên DX React/antd hơn semantics diagram;
X6 loại vì bundle nặng nhất và imperative lệch React mà không hơn semantics.

Ước lượng editor dùng được trên diagram-js: BPMN 6–9 tuần-người (palette nhóm,
30+ shape, properties schema từng loại, pool/lane, validate, import/export, deploy),
CMMN thêm 4–6 tuần-người trên cùng nền. So bpmn-js 6–10 tuần chỉ BPMN kèm watermark:
diagram-js không đắt hơn đáng kể và sạch license, lại dùng chung CMMN.
