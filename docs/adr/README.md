# ADR — architecture decision records

Một quyết định một file `NNNN-<slug>.md`, số tăng dần, không sửa quyết
định cũ (quyết định mới thay thế ghi rõ thay ADR nào). Ngoại lệ trong
`tools/arch/architecture-exceptions.tsv` phải trỏ tới một file ở đây;
`DependencyGraphTest` FAIL khi file không tồn tại hoặc ngoại lệ quá hạn.

Mẫu tối thiểu:

```markdown
# ADR-NNNN: <quyết định một câu>

Ngày: YYYY-MM-DD. Người quyết: <tên>. Trạng thái: hiệu lực | thay thế bởi ADR-XXXX.
Hết hạn/xét lại: YYYY-MM-DD (bắt buộc nếu là ngoại lệ cạnh).

## Bối cảnh
## Quyết định
## Hệ quả
```
