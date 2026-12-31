# Report2 live-leg scripts (31/12/2026, đội bổ sung A)
Stack cô lập DB15470/BE18110/FE15210, head nền 3462be45 (robert-report-20261231).
Chạy từ frontend/ để playwright/pdfjs resolve: node ../qa/report2-live/r2-live1.mjs (BASE/API hardcode 15210/18110, sửa nếu stack khác).
- r2-live1: R14 save/reload/export PDF, L30 blank table, tạo bảng+source, L29 panel, JRXML dialog probe.
- r2-live2: wizard double-click bind cột, L26 sort Pageless, L32 total/null, L33 JRXML overflow view/download, export PDF.
- r2-live3: L18 duplicate panel scan 14 tile (Cơ bản).
- r2-live5: L29 cell IMAGE + L18 Nâng cao 4 tile residual.
- r2-pdf: trích text PDF (pdfjs) cho paired canvas/print.
Seed dữ liệu qua API có nhãn (record type r2liveData3112), definition dựng qua designer UI thật.
