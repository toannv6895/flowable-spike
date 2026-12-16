# Spike bpmn-js / cmmn-js / dmn-js — 2026-12-16

Branch `spike-bpmn-cmmn-dmn` từ `dev` 53c2b37. Spike app ở `editor-spike/` (Vite + React 19.3.1, chạy `npm i && npm run dev`, port 5199), evidence `editor-spike/evidence/` (PNG local, snapshot không push binary). Không sửa code dev chính.

## Kết luận

| Thư viện | Phiên bản | Bảo trì | Bundle min/gzip | Watermark | Kết luận |
|---|---|---|---|---|---|
| bpmn-js | 18.33.1 (2026-11-20) | Tích cực | 582 KB / 170 KB | BPMN.IO góc phải dưới, bắt buộc | **GO có điều kiện watermark** |
| dmn-js | 18.1.0 (2026-11-18) | Tích cực | 1.147 KB / 339 KB | BPMN.IO, bắt buộc | **NO-GO, tự xây antd** |
| cmmn-js | 0.20.0 (2020-05-26) | Chết 6 năm | 388 KB / 118 KB | BPMN.IO, bắt buộc | **NO-GO, tự xây** |

Cả ba chung một app: JS 2,07 MB, gzip 611 KB. License cả ba: MIT + điều khoản watermark không được gỡ/che, phải hiển thị đầy đủ khi dùng trong website/app.

## bpmn-js — GO có điều kiện

- Palette icon dọc, canvas, context pad, kéo-thả chạy ngay trên React 19, 0 pageerror.
- Custom extension moddle `sr:reference formKey/slaKey` gắn vào userTask, xuất XML giữ nguyên thuộc tính — đường cho Form/SLA/Service reference picker trong properties panel tự xây (panel chính thức bpmn-js-properties-panel 5.65.4 MIT, nhưng định hướng Camunda; panel phải tự xây theo pattern form editor khả thi qua selection event + modeling API).
- XML xuất ra deploy thật vào Flowable OSS 8.0.0: process `loanProcess` start được, task `formTask` assignee `olivia` đúng. Service task delegateExpression giữ nguyên.
- Watermark: logo BPMN.IO nhỏ góc phải dưới canvas, nhìn thấy rõ trong evidence. Nội bộ: chấp nhận được. Thương mại: điểm trừ nhận diện, hoặc mua license Camunda, hoặc tự xây canvas.
- Ước tích hợp editor dùng được (palette nhóm, custom task, properties panel, validate, import/export, deploy): 6–10 tuần-người như kế hoạch.

## dmn-js — NO-GO, tự xây antd

- DRD + decision table có sẵn, hit policy FIRST giữ nguyên khi xuất XML; XML deploy + evaluate thật trên DMN engine OSS: salary 2000 → approved=true, 500 → false.
- Nhưng bundle nặng nhất (339 KB gzip), watermark bắt buộc, UX bảng không khớp chuẩn icon gọn chữ/antd hiện tại, expression FEEL trong khi Flowable dùng JUEL — vẫn phải dịch expression.
- Decision table là spreadsheet: tự xây antd Table 3–5 tuần-người, không watermark, khớp UI, validate tự viết tốt hơn Enterprise. Giữ kế hoạch DMN tự xây trước.

## cmmn-js — NO-GO

- npm latest 0.20.0 từ 2020-05-26, không release 6 năm. Spike thực tế: palette hiện nhưng import CMMN XML mẫu lỗi `TypeError: w is not a function`, canvas trống, xuất XML rỗng.
- Stage/sentry/plan item đặc thù Flowable (security policy, case page, user event listener) không có sẵn; fork thư viện chết tốn hơn tự xây trên SVG canvas như form builder. Ước tự xây 8–14 tuần-người.

## Rủi ro watermark

Điều khoản ghi rõ source hiển thị watermark không được sửa/gỡ, không được che. Sản phẩm nội bộ: rủi ro thấp, chỉ là logo nhỏ. Thương mại hoá: khách thấy thương hiệu bên thứ ba trong editor chính; lựa chọn là chấp nhận, mua license thương mại từ Camunda, hoặc tự xây canvas BPMN (gấp đôi chi phí đợt BPMN). Quyết định này cần Olivia chốt trước khi tích hợp bpmn-js vào dev.
