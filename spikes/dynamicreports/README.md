# Spike DynamicReports — kết luận

Ngày chạy: 2026-12-25  
Branch: `report-designer`  
Phạm vi: spike cô lập trong `spikes/dynamicreports/`, chưa đưa dependency vào
production reactor, chưa merge `main`.

## Kết luận adopt/build

**Spike kỹ thuật PASS, nhưng không adopt DynamicReports vào production ở thời
điểm này. Giữ JasperReports trực tiếp làm nền chính.**

DynamicReports fork Uni Basel dựng được dynamic columns, group hai cấp,
subtotal, grand total, crosstab và export PDF/XLSX/DOCX trên Java 21 +
JasperReports 7.1.1. Tuy nhiên `JasperDesignCompiler` hiện tại đã có
table/group/variable/matrix/crosstab cùng canonical schema, validator,
expression allowlist, dataset resolver tenant/RBAC/ABAC/masking và audit.
Phần DynamicReports tiết kiệm chủ yếu là boilerplate dựng bảng, trong khi vẫn
phải tự sở hữu schema, bảo mật, resolver, governor, audit, clean Excel và
golden test.

Ước lượng còn lại:

| Phương án | Upfront | Năm đầu |
| --- | ---: | ---: |
| JasperReports trực tiếp | 3,8–5,5 pw | 3,8–5,5 pw |
| DynamicReports adapter | 2,6–4,0 pw | 3,1–5,0 pw |

Tiết kiệm kỳ vọng khoảng 0,7–1,8 pw upfront và khoảng 0–1,2 pw sau bảo trì
fork năm đầu, dưới ngưỡng adopt tối thiểu 3 pw. Chỉ xét lại nếu nhu cầu adhoc
dynamic table tăng mạnh hoặc đo trực tiếp cho thấy phần table/crosstab còn lại
khó hơn ước lượng ít nhất 2 pw.

## Dependency đã pin

- `ch.unibas.medizin:dynamicreports-core:7.1.1`
- JasperReports/charts/fonts/pdf: `7.1.1`
- Java 21, Spring Boot parent `4.0.10`
- Jar DynamicReports: 1,2 MB
- SHA-256 jar:
  `71281413569156e8853ac2e0a99d903c10b34f2b70eaaa609e0a15ba211c5533`
- Package fork đã đổi từ `net.sf.dynamicreports...` sang
  `ch.unibas.medizin.dynamicreports...`; đây là lock-in/API divergence so với
  DynamicReports gốc.

Fork kéo `jasperreports-openpdf`, xung đột producer PDF với stack hiện tại
`jasperreports-pdf` + OpenPDF (`org.openpdf.text.DocumentException` không có
trên classpath hiện tại). Spike loại trừ:

- `net.sf.jasperreports:jasperreports-openpdf`
- `net.sf.jasperreports:jasperreports-json` (không dùng JSON datasource)

Sau loại trừ, PDF/XLSX/DOCX chạy trên đúng exporter stack hiện tại.

## Adapter spike

`DynamicReportsTableAdapter` chỉ nhận typed spec và `AuthorizedRows`:

- Cột động: string/integer/decimal/money/date/boolean.
- Tối đa 10.000 dòng, 50 cột, 2 group.
- Group/subtotal/grand total; crosstab một measure `SUM`.
- Locale `vi-VN`, timezone `Asia/Ho_Chi_Minh`, A4, DejaVu Sans.
- XLSX một sheet, ignore pagination, numeric giữ numeric, parse-back kiểm tra.
- Output cap 20 MB.

Không có input SQL, JDBC connection, URL, template path, expression,
scriptlet, class name hay JRXML. Các API nguy hiểm của thư viện như
`setDataSource(String, Connection)`, `QueryBuilder`, template URL/file và
scriptlet không được expose.

Bảo mật dữ liệu:

- Field key chỉ nhận `[A-Za-z][A-Za-z0-9_]{0,63}`.
- Cột ngoài `visibleFieldKeys` hoặc nằm trong `maskedFieldKeys` bị từ chối
  fail-closed.
- Field thừa trong row bị project bỏ trước khi vào DynamicReports.
- Text XLSX bắt đầu bằng `=`, `+`, `-`, `@` hoặc ký tự full-width tương ứng,
  kể cả sau khoảng trắng/tab/CR/LF, được escape chống formula injection.
- Giá trị sai kiểu bị từ chối thay vì ép kiểu âm thầm.

Spike giả định rows đã được server resolve theo tenant/RBAC/ABAC. Nó không tự
chứng minh resolver, audit hay per-report ACL; các lớp đó vẫn thuộc hệ thống
hiện tại nếu sau này tích hợp.

## Golden và hiệu năng

Chạy trên EC2 `i-0be1954808de1f257`:

(Code spike đã xoá 2027-01-02, deadcode batch2 — không chạy lại được từ
cây này; kết quả dưới đây là bằng chứng lịch sử của lần chạy spike.)

Kết quả: **7 test, 0 failure, 0 error, 0 skipped**.

Bao phủ:

1. Hoá đơn 200 dòng, tiếng Việt, group khu vực, grand total 20.100.000,
   PDF/XLSX/DOCX; field lương thừa không lộ; XLSX một sheet, numeric, không
   formula.
2. Công nợ group hai cấp khu vực/khách hàng, subtotal và grand total; bảng
   cân đối tổng 75.000.000.
3. Crosstab khu vực × tháng, PDF/XLSX, grand total 10.000.000.
4. Masked/invisible field fail-closed; field key chứa expression/SQL/URL/path
   bị từ chối.
5. Formula injection trong XLSX bị escape, số typed vẫn numeric; PDF giữ
   literal `=2+2`.
6. 10.000 dòng: XLSX 1.413 ms, PDF 1.306 ms trong lần chạy xanh cuối;
   XLSX một sheet/numeric total, PDF trên 100 trang.
7. Empty rows vẫn render tiêu đề, không bịa dữ liệu.

Ảnh evidence render từ PDF mẫu đã xoá cùng code spike (2027-01-02).

## SBOM, CVE, license

SBOM CycloneDX 1.6 (`sbom.cdx.json`) đã xoá cùng code spike
2027-01-02; tóm tắt dưới đây và dependency tree tại
`dependency-tree.txt` được giữ làm bằng chứng.

- 40 component required trong SBOM.
- Kiểm tra OSV theo purl ngày 2026-12-25: **0 vulnerability** được trả về.
  Đây là ảnh chụp tại thời điểm spike, không thay thế quét CVE định kỳ.
- License metadata: Apache-2.0: 28; LGPL: 7; BSD-3-Clause: 3;
  BSD-2-Clause: 1; thiếu metadata: 1.
- DynamicReports và JasperReports là LGPL.
- `com.github.librepdf:openpdf:1.3.43.jaspersoft.2` thiếu license metadata
  trong SBOM; đây là dependency của stack PDF hiện tại, cần xử lý ở cổng
  license production, không phải dependency mới do DynamicReports thêm vào.

(Lệnh sinh lại SBOM không còn áp dụng — pom của spike đã xoá.)

## Giới hạn chưa đóng

- DynamicReports tự sở hữu bước fill nên spike chưa áp governor
  timeout/max-pages tương đương renderer production. Tích hợp thật phải chứng
  minh cơ chế governor trước fill hoặc bọc execution có giới hạn thật; hằng số
  contract trong adapter không phải bằng chứng đã enforce.
- Chưa tích hợp canonical report schema, dataset resolver, RBAC/ABAC,
  audit hash-chain, per-report ACL, arch gate hay production reactor.
- Crosstab spike chỉ một measure `SUM`, trục string; chưa đo multi-measure,
  percentage, null bucket, cột rất rộng hay ký tự điều khiển.
- Clean Excel đã parse-back một sheet/numeric/no-formula, nhưng chưa thay thế
  golden trực quan đầy đủ cho mọi layout production.
- Fork một maintainer, package rename và lịch sử phát hành ngắn là rủi ro
  supply-chain/maintenance; pin exact và fallback Jasper trực tiếp là bắt buộc
  nếu xét lại.

## Nguồn tham khảo

- DynamicReports gốc: <https://github.com/dynamicreports/dynamicreports>
- Fork Uni Basel: <https://github.com/unibas-mtc/dynamicreports>
- Maven Central artifact:
  `ch.unibas.medizin:dynamicreports-core:7.1.1`
- JasperReports: <https://github.com/Jaspersoft/jasperreports>
