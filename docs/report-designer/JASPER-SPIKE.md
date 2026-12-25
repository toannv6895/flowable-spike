# Jasper adapter — kết quả spike 2026-12-25

## Kết luận

JasperReports **7.1.1** (LGPL) dùng được làm renderer adapter chính.
Adapter dựng `JasperDesign` bằng API từ schema đã validate, không sinh
JRXML: JRXML 6.x không nạp được trên Jasper 7 (đổi parser), nên tránh phụ
thuộc định dạng JRXML theo phiên bản. Schema vẫn là nguồn sự thật.

## Bằng chứng (test độc lập, chưa build trong reactor)

`JasperSpikeTest` 3/3, tổng module 14/14 PASS:

- Hoá đơn 200 dòng: phân trang ≥4 trang, header cột lặp mỗi trang,
  số trang, tổng `20.100.000` đúng định dạng vi-VN, xuất PDF/XLSX/DOCX.
- Công nợ group/subtotal 2 cấp (khách hàng → tuổi nợ): cộng nhóm
  `3.000.000`, cộng khách `7.000.000`, tổng `15.000.000`.
- Balance sheet group theo mục: tổng mục cân `8.000.000`, xuất PDF.
- Font tiếng Việt: DejaVu Sans từ `jasperreports-fonts`, text PDF trích
  xuất đúng dấu (kiểm bằng pdftotext trên bản probe 200 dòng/5 trang).

## Phát hiện cần nhớ

- PDF writer tách artifact `jasperreports-pdf` từ 7.0; thiếu là lỗi runtime.
- `jasperreports-pdf` kéo OpenPDF bản Jaspersoft từ JFrog — timeout khi
  spike. Khai trực tiếp OpenPDF gốc `1.3.43` từ Maven Central thì resolve
  và xuất PDF được; cảnh báo: tắt link-annotation tagging (PDF/UA) khi
  dùng OpenPDF gốc. Nếu cần PDF/UA phải quay lại bản Jaspersoft hoặc
  mua bản Professional.
- Style mặc định tự tham chiếu gây StackOverflow khi dựng bằng API:
  dùng `setStyleNameReference`, không `setDefaultStyle` + `setStyle`.
- Jasper 7 đổi API: `setResetGroup(String)`, `TextAdjustEnum.STRETCH_HEIGHT`
  thay `setStretchWithOverflow`, `SimplePdfExporterConfiguration` nằm ở
  package `net.sf.jasperreports.pdf`.

## Chưa làm (partial)

- Chart/barcode/QR/image element: adapter báo lỗi tường minh, lát sau.
- Crosstab/subreport: ngoài MVP.
- 1k/10k/100k dòng, golden PDF, tenant isolation thật, field masking
  end-to-end qua dataset resolver thật: chưa đo.
- Đăng ký module vào reactor (root pom/app/Dockerfile/index/arch) và
  build trong cây repo: bước integrator, chưa thực hiện.
