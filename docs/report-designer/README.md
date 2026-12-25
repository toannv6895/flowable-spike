# Report designer

## Trạng thái

Branch riêng `report-designer`, không merge `main` khi chưa duyệt. Phát triển theo từng phần nhỏ, đẩy ngay sau mỗi phần hoàn thành để tránh mất tiến độ khi resource bị xoá.

## Quyết định nền

- Thêm model type **Báo cáo** riêng cạnh Biểu mẫu và Trang mẫu.
- **Tổng quan** vẫn tách riêng vì dashboard tương tác/drill-down khác báo cáo in phân trang.
- Schema báo cáo của hệ thống là nguồn sự thật, version hoá và bất biến khi publish.
- Designer React tự sở hữu, dùng design system hiện tại.
- JasperReports là renderer adapter chính cho band/group/subtotal/subreport/crosstab/pagination/export.
- Không để JRXML thành nguồn sự thật duy nhất; server biên dịch schema đã validate sang JRXML.
- Template không chứa SQL, URL, credential hoặc code tự do.
- Server resolve dataset theo tenant/RBAC/ABAC, giới hạn dòng/thời gian, audit view/print/export.
- PDF là đầu ra canonical cho preview và in. XLSX là đầu ra dữ liệu riêng; DOCX không hứa pixel-identical với PDF.

## Công thức runtime

```text
Report definition
→ validate/compile
→ resolve parameter + dataset có phân quyền
→ sort/group/aggregate theo scope
→ expand band/data-region
→ measure bằng font thật
→ pagination theo page box + break/keep rules
→ paginated display list
→ preview/print PDF
→ exporter XLSX/DOCX/HTML/CSV
```

## Phạm vi MVP

- A4/A5/Letter, portrait/landscape, margin, header/footer, watermark, số trang.
- Band: title, page header, group header, detail, group footer, summary, page footer, no-data.
- Element: text, field, image, line, shape, table, chart cơ bản, barcode/QR, signature.
- Một dataset chính, parameter/filter, group tối đa 2 cấp.
- Aggregate: sum, count, average, min, max; reset/increment/evaluation scope rõ ràng.
- Expression AST + picker + allowlist hàm/toán tử.
- Repeat header, keepTogether, keepWithNext/Previous, breakBefore/After, orphan/widow.
- Preview PDF thật, in, export XLSX dữ liệu, publish/version/rollback.
- Quyền design/publish/view/print/export tách riêng.

## Ngoài MVP

- Subreport lồng sâu, crosstab kéo thả, DOCX pixel-perfect.
- SQL/code tự do trong template.
- Import JRXML/RDL tuỳ ý.
- Knuth-Plass cho pagination; thuật toán này chỉ tối ưu ngắt dòng đoạn văn.

## Spike bắt buộc trước khi chốt adapter

Ba mẫu: hoá đơn 200 dòng, công nợ group/subtotal 2 cấp, balance sheet/expense. Đo font tiếng Việt, header lặp, hàng cao động, tổng trang, preview↔PDF, XLSX/DOCX, 1k/10k/100k dòng, field masking, tenant isolation, expression security và golden PDF.

## Thứ tự đẩy từng phần

1. Schema + ADR + ví dụ.
2. Validator + expression AST + dataset contract.
3. Jasper adapter/spike + golden tests.
4. Designer React kéo thả + property panel.
5. Preview/print/export + RBAC/audit/job.
6. UI Gate + Senior QA + Architect nghiệm thu.

Integrator 2026-12-25: da hop nhat fix fat-jar + dang ky arch
+ print/parameter allowlist/ep kieu tu nhanh BE/FE vao branch
nay, HTTP that preview/print/export PDF/XLSX/DOCX PASS tren
PostgreSQL (evidence: docs/evidence-report-integrate/).
Partial con lai: dataset chi RECORD_TYPE, chua job nen/cache
bien dich/gioi han dong bo theo so do 1k/10k, validator chua
enforce schema day du, UI Gate chua dat 9, chua merge main.
