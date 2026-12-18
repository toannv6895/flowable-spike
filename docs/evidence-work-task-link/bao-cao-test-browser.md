# Work task link + bo UUID tho (2026-12-18)

Provenance: "Review loan case" la ten human task trong seed CMMN local
`SampleCaseService` (loanCaseSample), khong phai observed Enterprise;
button xau la class `link-btn` local chua co CSS nen hien dang nut mac
dinh cua trinh duyet, UUID phia duoi la taskId local tu hien.

Fix: ten task thanh link gon icon CheckSquare + nhan, bo UUID o bang
task/detail/header/instance/file, cot Instance hien Case/Process,
thong bao dung ten thay id.

Kiem chung Chromium that: 6/6 PASS, pageerror 0, mobile 390
scrollWidth=390, khong con UUID tho tren Tasks/detail.
Vitest 333/333, build OK. Loi tsc DashboardsPanel `dashed` co san
tu batch truoc, khong lien quan.
