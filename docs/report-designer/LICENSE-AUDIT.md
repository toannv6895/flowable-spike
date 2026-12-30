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

## Export RTF/TEXT/ODT/PPTX (MISSING-A, 2026-12-29)

Adopt, không build, không thêm dependency: `JRRtfExporter`,
`JRTextExporter`, `JROdtExporter`, `JRPptxExporter` nằm sẵn trong
core jar JasperReports 7.1.1 đã adopt ở trên (LGPL-3.0, bản mới
nhất 7.1.1 phát hành 2026-11, dự án còn maintain; cùng nghĩa vụ
LGPL như PDF/XLSX/DOCX, không fork/patch, link động qua Maven).
Tự viết exporter RTF/ODT/PPTX là cơ học khó (grid layout, zip
package, font/unicode escape) không có lợi thế; phần tự sở hữu chỉ
là adapter mỏng trong `JasperReportRenderer` (config, trần trang/
output như PDF, extension/media type) + gate EXPORT/ACL dùng chung
mọi format. TEXT là format phân trang như PDF (không phải data
export như XLSX/CSV) nên trần 500 trang áp dụng; lưới ký tự suy từ
bề rộng trang tác giả, UTF-8 BOM + CRLF.
Giới hạn đã đo (2026-12-29, parse-back + perf): RTF của
JRRtfExporter ghi một shape cho mỗi print element (~9,3KB/dòng
bảng 4 cột; 1.000 dòng = 9,3MB) nên bảng rộng 10.000 dòng có thể chạm trần
output 20MB và bị từ chối tường minh (không cắt file im lặng);
definition chuẩn ở trần 10.000 dòng vẫn qua governor test.
Muốn hết giới hạn cho bảng rộng phải tự viết RTF table writer
(build) hoặc chấp nhận trần hiện tại.
TEXT là plain text: hyperlink chỉ còn nhãn (không có metadata
link), file rỗng nhỏ tự nhiên; ODT/PPTX/RTF giữ hyperlink target.

## Lane B barcode/chart (2026-12-29)

| Thành phần | Version | License | Vai trò | Quyết định |
|---|---|---|---|---|
| ZXing core (đã có) | 3.5.3 | Apache-2.0 | CODE39/EAN8/UPC-A/UPC-E/ITF/DataMatrix + CODE128/EAN13/QR | **Adopt**: một encoder phủ hết, kèm decoder làm oracle test; chỉ tự viết adapter check-digit + integer module scaling |
| Barcode4J / jasperreports-barcode4j | 2.1 (2012) | Apache-2.0 | cùng symbologies qua component Jasper | **Không adopt**: encoder dormant từ 2012, thêm stack barcode thứ hai cạnh ZXing đã pin cho QR |
| JsBarcode (đã có) | 3.12.3 | MIT | canvas/Pageless 1D (CODE39/EAN/UPC/ITF) | **Adopt** tiếp, không deps mới |
| @zxing/library | 0.21.3 | MIT | canvas/Pageless DataMatrix (lazy chunk) | **Adopt**: cùng họ ZXing với BE nên màn hình/in encode giống nhau; pin 0.21.3 vì 0.22+ yêu cầu node >= 24 (EC2 node 20), license MIT ở bản này |
| bwip-js | 4.11.4 | MIT | DataMatrix + 100 symbologies | **Không adopt**: bundle mọi encoder (~3,6 MB unpacked) cho một symbology, khác họ encoder với BE |
| JasperReports charts (đã có) | 7.1.1 | LGPL-3.0 | BAR3D/PIE3D/GANTT native (`ChartTypeEnum`) | **Adopt**: không tự vẽ 3D/Gantt ở BE; FE Pageless tự vẽ Gantt/3D cue từ cùng số liệu (geometry đơn giản, oracle là ngày/tiến độ in kèm) |

Giới hạn đã biết: DataMatrix qua ZXing chỉ Latin-1 (không ECI/UTF-8)
— chữ tiếng Việt fail-closed ở validator/renderer, dùng QR.
CODE39 không có chữ thường: render chuẩn hoá hoa, nhãn in đúng dạng
máy quét đọc lại.

## Arial catalogue / Arimo metric equivalent (devH, 2026-12-30)

Toàn chốt: tự tìm, kiểm tra, tải về. Arial là font độc quyền
Monotype, không bundle/phân phối lại trong sản phẩm.
Catalogue hiện "Arial", definition giữ tên Arial, nhưng
render/export PDF/Pageless/canvas dùng Arimo — font mở
metric-compatible với Arial (cùng advance width, không
reflow), ghi rõ trong UI là "Arial (tương đương metric
Arimo)", không claim Arial thật. Khách upload Arial có
licence qua font upload thì file thật override Arimo ở
prepare time. XLSX/DOCX/HTML giữ tên Arial cho viewer có
Arial thật.

| Thành phần | Nguồn | License | Kiểm chứng | Quyết định |
|---|---|---|---|---|
| Arimo variable `Arimo[wght].ttf` + Italic | google/fonts `ofl/arimo` (raw.githubusercontent) | SIL OFL 1.1 (`OFL-Arimo.txt` kèm repo) | sha256 e43898b1… / a80fc54f…; METADATA subsets có vietnamese | **Adopt**: static instance wght 400/700 bằng fontTools varLib.instancer, cmap tiếng Việt 137/137 codepoint cả 4 file |
| Arial thật | Monotype proprietary | Độc quyền, không licence phân phối | — | **Không bundle**; chỉ qua tenant font upload có licence |
| Liberation Sans | Croscore/URW | OFL | Glyph Việt bản cũ thiếu, metric Arial | Không chọn: Arimo subset Vietnamese rõ ràng hơn |

Static files: Arimo-Regular/Bold/Italic/BoldItalic.ttf ở
`fonts/report/` (BE, PDF embed) và `frontend/src/assets/fonts/`
(canvas/Pageless @font-face), mỗi file ~320-347KB.
