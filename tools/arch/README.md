# Bản đồ agent — tools/arch

Điểm vào để tra cứu module là [`modules/README.md`](../../modules/README.md)
(index: trách nhiệm, nhóm, cặp dễ nhầm, sơ đồ phụ thuộc sinh tự động).
Luật kiến trúc sống ở `docs/architect-rules.md`. File này chỉ là bản đồ
công cụ: lệnh nào làm gì, file nào là nguồn sự thật, và quy trình thêm
module. Mọi công cụ suy danh sách module từ `<modules>` của root
`pom.xml` — không hard-code danh sách module hay đường dẫn platform.

## Nguồn sự thật

| Thứ | Nguồn | Ai kiểm |
|---|---|---|
| Danh sách module, tầng, đường dẫn | root `pom.xml` `<modules>` | `check-index`, `DependencyGraphTest` |
| Cạnh phụ thuộc nội bộ | dependency `com.example:spike-*` trong pom từng module (sinh từ import thật) | `DependencyGraphTest`, ratchet |
| Trách nhiệm/nhóm từng module | `modules/README.md` + taxonomy `GROUPS` trong `check-index` | `check-index` |
| Nhóm platform (máy đọc) | `tools/arch/groups.tsv` | `check-index` đối chiếu index |
| Import ngoài → artifact | `tools/arch/import-artifact.tsv` | `generate-poms.py` (fail-closed), `DependencyGraphTest` |
| Khai-không-import có lý do | `tools/arch/declared-not-imported.tsv` | `DependencyGraphTest` |
| Ngoại lệ cạnh có hạn + ADR | `tools/arch/architecture-exceptions.tsv` (đích: 0 dòng) | `DependencyGraphTest` |
| Baseline ratchet | `app/src/test/resources/architecture-baseline.txt` | `ArchitectureRatchetTest` (integrator giữ) |

## Lệnh tra cứu và build

```bash
tools/arch/list-modules                 # bảng module/tầng/nhóm/file/cạnh
tools/arch/list-modules --tier surface  # lọc theo tầng (--group, --json, --tsv)
tools/arch/graph                        # adjacency theo tầng
tools/arch/graph --module form          # form phụ thuộc gì (cây)
tools/arch/graph --module web --reverse # ai phụ thuộc web
tools/arch/graph --mermaid              # sơ đồ mermaid từ Maven graph
tools/arch/build-module form            # mvn -pl modules/platform/form -am test
tools/arch/build-module form --goal compile
tools/arch/build-module form --test-class <TestClass>
tools/arch/build-module app --goal verify   # cổng đầy đủ, nặng
```

`build-module` mặc định `-am` (build kèm dependency nội bộ từ reactor,
không dựa local repository cũ); `--dry-run` in lệnh, `--no-am`,
`--offline`, thêm tham số mvn sau `--`. Một heavy job tại một thời
điểm: không chạy song song hai reactor build trên cùng máy.

## Thêm module mới

Module mới cần architect duyệt trước (tiêu chí tầng/nhóm, quy ước tên ở
charter tăng trưởng + `docs/architect-rules.md`). Khi đã duyệt:

```bash
tools/arch/new-module <name> --tier platform --group business-operations \
    --responsibility "Một câu: module này sở hữu gì." \
    --not-responsible "Việc kề bên do module khác sở hữu (tên module)." \
    --depends kernel,web
```

Script sinh từ `tools/arch/templates/` (pom, `package-info.java` gốc +
`api/package-info.java`) và đăng ký đủ mọi điểm, thiếu một là
`check-index` đỏ: root pom (`<modules>` + `dependencyManagement`), app
pom, dòng `COPY pom` trong `Dockerfile`, dòng index đúng bảng
tầng/nhóm, taxonomy `GROUPS` + kỳ vọng số module trong `check-index`,
`groups.tsv` (platform); rồi chạy `check-index --write` + `--check`.
Tên vi phạm quy ước (tên túi, hậu tố implementation, số bước/phase, hậu
tố `model` ngoài surface), cạnh ngược tầng và cạnh surface→surface
ngoài allowlist bị từ chối trước khi ghi; `--dry-run` xem kế hoạch.
Module kernel thứ hai bị từ chối: cần ADR.

Sau khi sinh, còn việc của người/integrator: cập nhật số đếm trong văn
xuôi đầu index, thêm module vào TIER map + baseline của ratchet, viết
code trong `<module>.api` trước, thêm import xong chạy
`tools/arch/generate-poms.py --place` để sinh lại dependency list
(không sửa tay; `--depends` ban đầu phải khớp import thật, generator
bỏ cạnh không có import), chạy `tools/arch/check-index --write` sinh
lại sơ đồ, build bằng `build-module`, đóng đợt bằng `arch-gate`.

## Sinh pom và cổng kiến trúc

```bash
tools/arch/generate-poms.py           # sinh staging-poms/ để review
tools/arch/generate-poms.py --place   # đặt pom vào cây
tools/arch/generate-poms.py --check   # pom trong cây == staging?
tools/arch/check-index --check        # index/root pom/đĩa/graph/Dockerfile
tools/arch/check-index --write        # sinh lại đoạn generated:deps
tools/arch/arch-gate                  # ratchet + dependency test + check-index
```

`arch-gate` là cổng chống drift local/EC2 bắt buộc khi đóng mỗi đợt
việc (GitHub Actions chờ quyết định riêng); không chạy = đợt chưa
đóng. Dependency list trong pom là sinh từ import thật qua
`import-artifact.tsv`: thêm import ngoài mới mà chưa có dòng trong
bảng thì generator fail-closed — thêm dòng bảng trước, không khai tay
vào pom.
