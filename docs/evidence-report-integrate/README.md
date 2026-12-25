# Evidence integrator Bao cao 2026-12-25

Hop nhat report-be-20261225 (6b20fb78) + report-fe-20261225
(09f1a992) vao report-designer (4f845728), khong merge main.
Giu API/resolver server-side + UI Gate redesign + Design shell
cua report-designer; mang fix fat-jar jar:nested compiler
classpath, dang ky arch con thieu (generator/declared/baseline/
ratchet), print endpoint, parameter allowlist, ep kieu gia tri
ban ghi (decimal chuoi -> BigDecimal) tu nhanh BE/FE. Khong
lay API /api/reports/* gui rows client cua nhanh BE/FE.

Kiem chung tren EC2, fat jar cong phu 18099 + PostgreSQL
dung-mot-lan: preview/print/export PDF/XLSX/DOCX 200 rows=3
(du lieu ban ghi that), persona khong quyen 403, parameter la
400. Report test 17/17, security interceptor 7/7, arch-gate
PASS, frontend tsc sach, vitest reportdesigner 7/7, build ok.

01-report-designer-1440.png: designer desktop 1440x900 trong
Design shell (model invoiceReport, nguon Dong hoa don).
Tu cham ~7,5-8/10, chua dat UI Gate 9: canvas/panel con trong
day voi definition it band, chua table wizard/group-total UI,
chua capture empty/readonly/no-permission/preview PDF.
