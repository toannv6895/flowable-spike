# Report designer — license audit (2026-12-25)

Adopt-vs-build: engine cơ học khó (pagination/group/subtotal/export)
adopt qua adapter; schema/designer/dataset/RBAC tự sở hữu.

| Thành phần | Version | License | Vai trò | Rủi ro/ghi chú |
|---|---|---|---|---|
| JasperReports + pdf/fonts/charts | 7.1.1 | LGPL-3.0 | renderer adapter, không sửa mã nguồn thư viện, link động qua Maven jar | LGPL cho phép dùng trong sản phẩm đóng khi không sửa thư viện và người nhận có thể thay thư viện; không fork/patch. Cần kèm thông báo license + mã nguồn thư viện khi phân phối on-prem. SaaS không phân phối binary thì nghĩa vụ nhẹ hơn, vẫn ghi attribution. |
| ZXing core | 3.5.3 | Apache-2.0 | barcode/QR encoder | permissive, kèm NOTICE |
| OpenPDF | 1.3.43 | LGPL-2.1/MPL-2.0 (dual) | PDF writer runtime của jasperreports-pdf | như LGPL trên |
| DejaVu Sans (jasperreports-fonts) | theo 7.1.1 | DejaVu license (permissive) | font tiếng Việt | kèm license font |
| pdfme / ReportWright / open-reports | — | MIT | chỉ tham khảo UX, chưa adopt | spike riêng nếu thay engine |
| ReportBro | — | AGPL/commercial | chỉ tham khảo UX | không adopt (AGPL) |
| BoldReports/ActiveReports/Telerik/DevExpress/Stimulsoft | — | thương mại | chỉ học hành vi clean-room | không copy code/asset/layout/text |

Quyết định: giữ JasperReports qua adapter, schema canonical là nguồn
sự thật nên thay engine (ReportWright/open-reports MIT) là đổi adapter,
không đổi định nghĩa báo cáo của khách. Trước phát hành on-prem:
đóng gói THIRD-PARTY-LICENSES + nguồn LGPL tương ứng version.
| DynamicJasper | 7.0.0 (Maven) | LGPL-3.0 | chỉ spike đánh giá builder crosstab/subreport 2026-12-25 | không adopt: builder hẹp tự viết trên API Jasper trực tiếp rẻ hơn thêm schema/API song song + rủi ro tương thích version; không fork |
