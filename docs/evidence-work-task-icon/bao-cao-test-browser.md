# Work task icon + bo detail trung (2026-12-18)

Olivia: "Review loan case" nen la icon button sau button edit; phan duoi
co task detail + "Loan case (sample)" dung de lam gi.

Tra loi: "Review loan case" la task dang chon, panel duoi la task detail
chinh; "Loan case (sample)" la case seed mau (loanCaseSample) chua task
do, panel case detail cua Work con render ke ca khi dang o Tasks — trung
lap that, cung bang task xep tren detail.

Fix: bo bang task, icon edit (Mo form) + icon review (Xem chi tiet) tren
card danh sach, ten task text gon; task detail chi o Tasks, case/scope
detail chi o Work; bo section instance an trong DOM. Mot detail duy nhat.

Kiem chung Chromium: 7/7 PASS pageerror 0, mobile 390 scrollWidth=390.
Vitest 333/333, build OK.
