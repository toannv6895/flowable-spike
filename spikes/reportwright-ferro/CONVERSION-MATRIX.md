# Conversion matrix (draft, chờ evidence chạy thật)

| Semantics | Jasper IR canonical | ReportWright JSON | Ferro JRXML/.ferro |
|---|---|---|---|
| Schema nguồn sự thật | ReportDefinition + flow IR | reportwright/report@1 | JRXML 6/7 hoặc .ferro |
| Designer | Custom React | Drag-drop viewer/designer | Browser designer (cần verify độ sâu) |
| Table/group/subtotal | Có, group 3 cấp | Docs: có | JRXML band/group |
| Merge rows Tên hàng | MERGE_ROWS rowspan + continuation | Cần chạy thật | JRXML rowspan/merge cần chạy thật |
| Master-detail | Có policy continuous/new-page/keep | Table group/subreport | Group/subreport |
| Width solver | Content-aware project | Cần verify | JRXML authored width |
| Pageless | Custom server feed | Viewer paging, không đồng nghĩa Pageless | HTML preview |
| Security | Resolver/RBAC/masking/audit | Pushed data only, tắt SQL/URL | Expression allowlist, resource fence |
| Export | PDF/XLSX/DOCX | PDF/XLSX/DOCX/PPTX/HTML/CSV | PDF/XLSX/DOCX/PPTX/ODS/HTML/CSV |

Nguyên tắc: canonical schema ở project, adapter một chiều; không dual designer/engine production nếu chưa thắng oracle.
