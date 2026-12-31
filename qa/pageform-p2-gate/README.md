# Page/Form P2 gate harness (G1/G2/G3)

Denominator thật tại base fg2 `5f24f7c1`: **Form 96 / Page 98**
(PALETTE 99; Form trừ 3 pageOnly `datatable/kpi/scopeDetail`, Page trừ
`userEventListenerButton`). Graph/task ghi ngược 98/96 — harness dùng số
thật từ `paletteFor`/registry, tổng 194 khớp. Baseline sinh bằng
`gen-baseline.py`, freeze bằng `pageformGate.test.ts` (type mới chưa qua
gate + chưa cập nhật baseline kèm ledger PASS thì test đỏ).

Chạy live (stack cô lập, heavyq chromium):
`BASE=http://127.0.0.1:15303 OUT=<evidence> MODEL=form node frontend/e2e/pageform-p2-gate.e2e.mjs (chạy từ frontend/ để resolve playwright)`
(tương tự `MODEL=page`; `TYPES=a,b` để bisect chunk fail).

PASS từng component = insert qua palette designer thật + canvas có item
+ deploy PUT 2xx + GET lại definition còn type + preview wrapper
`data-preview-component` render h>0 + pageerror chunk = 0.
Validate-only không tính PASS. Gate đạt chỉ khi 96/96 + 98/98.
