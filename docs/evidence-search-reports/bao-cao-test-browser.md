# Evidence — Search index + Reports heat-map (frontend) 2026-12-18

Script: `search-reports-check.mjs` (seed qua API thật + Chromium thật,
backend jar local 8080 + Vite 5173, tắt stack sau test).

Seed: 6 sample case + 5 sample process (`applicant=SearchSeed i`),
claim/complete 2 task, 1 task due quá khứ (overdue).

Kết quả: **tất cả PASS, pageerror 0** (chạy lại lần 2 sau khi sửa seed
outcome `approve` + preset mặc định 7d + heat-map tự cuộn tới cột mới nhất).

- API: search `q=loan` total 22; search biến `q=SearchSeed` total 10;
  heat-map matrix tổng = total 22, max 9, rows 3; human-tasks group
  olivia count 11 / open 9 / completed 2 / overdue 1.
- UI Reports: 6 thẻ tổng thật 6/6/5/5/22/11, bảng groups + bar.
- Heat-map: 21 ô (7d × 3 status), 3 ô có màu, 2 sắc độ, legend 0–9,
  tooltip/nhãn count, cuộn ngang khi nhiều cột.
- Đổi group-by status→type: rows assigned/completed/running →
  case/process/task. Đổi date-range: 30d = 30 cột, 7d = 7 cột, All = 1 cột.
- Human tasks: cột Open/Done/Overdue + instances bấm mở được.
- Ctrl+K global search: gõ `loan` ra task/process, chọn mở đúng
  Task detail hiện có.
- Mobile 390: không tràn ngang trang (overflow 0).

Screenshot: `01-reports-overview.png`, `02-heat-map.png`,
`03-date-range-group-by.png`, `04-global-search.png`,
`05-search-detail.png`, `06-mobile-390.png` (PNG giữ local, snapshot
push không nhận binary như các batch trước).
