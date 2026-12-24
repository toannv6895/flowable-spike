# Architect rules — luật kiến trúc thường trực

Tài liệu sống, hiệu lực từ bước 8c refactor (2026-12-23). Mọi dev/agent
làm việc trên cây này tuân theo; QA verify trích rule cụ thể trong
finding, không trích cảm tính. Sửa tài liệu này qua ADR (§9), không sửa
lặng để hợp thức hoá code đã viết.

## 0. Nguồn sự thật và thứ tự ưu tiên

| Nguồn | Vai trò |
|---|---|
| `pom.xml` gốc (`<modules>`) | Danh sách module + tầng (theo đường dẫn `modules/<tầng>/<module>`) |
| `modules/README.md` | Index: trách nhiệm từng module, nhóm index, lệnh build/tra cứu |
| Tài liệu này | Luật: tầng, cửa api, đặt tên, admission, ngoại lệ, tăng trưởng |
| `ArchitectureRatchetTest` + `architecture-baseline.txt` | Ép máy coupling source: cạnh, cặp non-api, tier, api-surface |
| `DependencyGraphTest` + `tools/arch/*.tsv` | Ép máy đồ thị Maven: tầng/allowlist/acyclic/import↔pom/ngoại lệ/literal |
| `tools/arch/check-index` | Ép máy index khớp root pom, package-info, sơ đồ deps sinh tự động |
| `docs/adr/NNNN-*.md` | Quyết định đổi luật/ngoại lệ, có ngày và người quyết |

Mâu thuẫn giữa các nguồn là finding kiến trúc, không tự chọn nguồn tiện
hơn. Xanh máy là điều kiện cần, chưa đủ: luật ngữ nghĩa (module có đúng
trách nhiệm không, hợp đồng có rò capability không) vẫn cần architect
review.

## 1. Luật tầng

`modules/{kernel,core,platform,surface}/<module>` + `app/`, package
phẳng `com.example.spike.<module>` (rename: §8), một module một artifact
Maven `spike-<module>`, root pom liệt kê trực tiếp mọi module, **không
pom trung gian** ở `modules/` hay folder tầng.

- kernel → không module nội bộ nào (fan-out 0); framework chỉ
  `spring-context` + `jackson-databind` (§5).
- core → kernel, core (cạnh core-nội bộ chỉ allowlist §3).
- platform → kernel, core, platform.
- surface → kernel, core, platform; surface → surface chỉ allowlist §3.
- Không ai → `app`; `app` khai đủ mọi module (assembly, component scan
  từ package gốc, cấm `scanBasePackages`).
- Đồ thị dependency nội bộ phải acyclic. Vòng mới = dừng, thiết kế lại
  hợp đồng/port, không khai dependency thiếu dựa transitive classpath
  (ranh giới giả, cấm tuyệt đối).

**Giới hạn ghi thẳng:** platform → platform không bị hạn chế theo tầng.
Maven chỉ ép DAG + biên kernel/core/surface; ranh giới trong platform
dựa ratchet (cạnh/cặp non-api/api-surface), cửa api (§2) và
PORT_CONSUMERS. Không ai được tuyên bố "Maven đã ép xong ranh giới
platform".

Tiêu chí xếp tầng khi thêm module (§7): kernel = vocabulary thuần,
fan-out nội bộ 0, admission §5; core = chuẩn engine (BPMN/CMMN/DMN và
hạ tầng dùng chung của chúng), không controller, không biết platform;
platform = năng lực dùng lại được, không biết surface; surface = bề mặt
người dùng/authoring, được biết xuống. Nhóm index trong
`modules/README.md` là nhóm trách nhiệm để tra cứu, **không** tạo quyền
phụ thuộc và không phải tầng con.

## 2. Cửa api và vị trí class

- `<module>.api` phẳng là cửa công khai duy nhất của module (kernel:
  toàn bộ kernel là hợp đồng). Module khác chỉ tham chiếu class trực
  tiếp trong `api`, không subpackage của `api`, không lớp nội bộ
  (`application`/`domain`/`infrastructure`/`engine`/`execution`/`http`),
  không class ở gốc module.
- Cấm tham chiếu chéo `*Controller`, `*ExceptionHandler`, `ApiPaths`
  của module khác, dưới mọi cách viết (import, FQCN inline, literal).
- File trong `api` không tham chiếu ruột module mình ngoài `api` phẳng
  và không tham chiếu lớp nội bộ module khác: chữ ký hợp đồng không rò
  type nội bộ.
- Vị trí class: hợp đồng/port/DTO/exception vocabulary ở `api`; use-case
  service ở `application`; logic thuần ở `domain`; persistence/adapter
  ngoài ở `infrastructure`; controller/handler/paths ở `http`. Module
  nhỏ bỏ lớp rỗng, không tạo folder cho đủ bộ. Gốc module chỉ
  `package-info.java` (ghi tầng + trách nhiệm một câu, khớp index).
- FQCN string literal là coupling thật: literal nêu class non-api của
  module khác là vi phạm; literal nêu class `api` của module khác phải
  có dependency đã khai; literal package chéo module chỉ ba scope
  exception-handler đã đặt tên trong `DependencyGraphTest`
  (design → usermodel/businessapimodel/testmodel). Đổi tên/dời class
  phải grep literal + `basePackages` trước.
- Ngoại lệ non-api duy nhất có tên: `SHARED_AUTHORING_KIT` — đúng 9 cặp
  (ba model-type kế thừa abstract service + entity + repository của
  design). Cặp thứ 10 hoặc module khác chạm kit = FAIL. Trigger xét lại
  composition: thêm model-type thứ tư, hoặc sửa kit vì tính năng; khi
  đó thiết kế con riêng kèm differential schema + transaction.

## 3. Allowlist đóng băng

Surface → surface (8 cạnh): `businessapimodel->design`,
`governance->design`, `inspect->design`, `inspect->testmodel`,
`testmodel->design`, `usermodel->design`, `workspaceapp->design`,
`workspaceapp->governance`.

Core-nội bộ (5 cạnh): `bpmn->dmn`, `bpmn->engineshared`, `cmmn->dmn`,
`cmmn->engineshared`, `dmn->engineshared` (cộng kernel cho mọi module
thật sự import kernel).

Cạnh mới ngoài allowlist = thay đổi luật: architect duyệt + ADR trước
khi viết code, `DependencyGraphTest` FAIL cho tới khi allowlist và ADR
cùng vào một diff. Driven port/writable contract giữ consumer allowlist
(PORT_CONSUMERS trong ratchet): consumer mới là thay đổi luật, không
phải sửa baseline.

## 4. Dependency khai trực tiếp

- Import trực tiếp = khai trực tiếp trong pom của module, kể cả khi
  starter đã kéo transitive. `DependencyGraphTest` đối chiếu hai chiều:
  import mà không khai = FAIL (kể cả import nhờ transitive của internal
  dependency, Maven biên dịch xanh vẫn đỏ); khai mà không import =
  FAIL ngoài hàng miễn trừ có lý do trong
  `tools/arch/declared-not-imported.tsv` (runtime/assembly/test);
  hàng miễn trừ hết dùng (stale) cũng FAIL.
- Bảng prefix import → artifact là hợp đồng chung
  `tools/arch/import-artifact.tsv` (prefix dài nhất thắng, fail-closed
  khi chưa có hàng). Thêm thư viện ngoài = thêm hàng vào bảng + khai
  pom + lý do trong diff; không đoán tên artifact, kiểm chứng bằng
  `dependency:tree`/jar thật.
- Version chỉ ở root pom `dependencyManagement`; pom module không khai
  version, không `optional`, scope chỉ compile/runtime/test. Starter
  assembly (`flowable-spring-boot-starter`, starter-web/flyway/actuator,
  driver, script engine) chỉ ở `app`; library module khai đúng artifact
  mình import. `bpmn`/`cmmn`/`dmn` cấm web/JPA/boot.
- Pom sinh bằng `tools/arch/generate-poms.py` từ source; sửa tay danh
  sách dependency mà không sửa source/bảng là drift, cổng sẽ bắt.
- Test ở lại module chỉ khi mọi import xuyên module là `api` của
  dependency đã khai; còn lại về `app/src/test`. Cấm test-jar giữa
  module.

## 5. Admission kernel và engineshared

- Vào kernel: vocabulary thuần dùng bởi ≥3 module, không trạng thái,
  không policy, không biết module nào; framework allowlist đúng hai
  artifact §1, thêm artifact thứ ba là finding kiến trúc cần ADR.
  Tripwire `kernelImports`/`kernelClasses`/`kernelPublicMembers` tăng
  cần admission review ghi lý do trong cùng diff.
- `engineshared` là hạ tầng dùng chung của core, ngoại lệ tên duy nhất
  của quy ước đặt tên (§7). Nó đang mang nợ persistence có tên
  (spring-boot + starter-data-jpa + spring-tx vì seed runner và
  entity/repository thật); tách persistence khỏi engineshared là việc
  riêng có thiết kế, không tiện tay. Không dồn năng lực platform vào
  engineshared để né luật tầng.

## 6. Đặt tên

- Module: danh từ năng lực số ít, viết liền chữ thường
  (`serviceregistry`, `dataobject`); hậu tố `model` được bảo vệ cho
  model-type (`usermodel`, `businessapimodel`, `testmodel`) — ngoại lệ
  có tên duy nhất `recordmodel` ở platform (mô hình định nghĩa loại
  bản ghi, không phải model-type; ADR-0002); cấm tên
  túi (`common`, `util`, `shared` — trừ `engineshared` đã admission),
  cấm số đợt (`modeltypes3`), cấm hậu tố implementation
  (`-impl`, `-service` cho module). Tên module = tên folder = segment
  package = hậu tố artifact `spike-<module>`.
- Class hợp đồng: port lái ra ngoài (driven) hậu tố `Port`; sự kiện
  hậu tố `Event`; DTO qua biên là `record`; exception vocabulary ở
  `api` kèm error code ổn định. Không đặt tên hợp đồng theo impl
  (`JpaX`, `RestX` ở `api`).

## 7. Charter tăng trưởng và trigger xét lại gói C

Chỗ đặt dự kiến cho 7 module AI/MCP khi được giao việc (chưa phải việc
đã giao): `agentapi` → platform/nhóm vận hành, `agentmodel` → surface,
`modelgateway` → platform/tích hợp, `agentruntime` → platform/vận
hành, `knowledgebase` → platform/dữ liệu, `mcpclient` → platform/tích
hợp, `mcpserver` → surface. Sau AI/MCP: platform 29, surface 11, tổng
45 + app — chưa tự biện minh cho folder nhóm (gói C).

**Trigger C đo được** — bất kỳ trigger nào chạm ngưỡng thì mở review C
(không tự chuyển):

1. platform ≥ 40 module, hoặc tổng ≥ 52 module.
2. Thêm ròng ≥ 8 module trong 6 tháng.
3. Dev toàn thời gian thứ hai tham gia, hoặc onboarding ≥ 2 người
   trong 12 tháng.
4. Một nhóm index > 10 module, hoặc 3 module mới liên tiếp tranh cãi
   xếp nhóm.
5. ≥ 3 sự cố/quý tìm sai/đặt sai module, hoặc index drift gây hậu quả.
6. Benchmark điều hướng: C+index hơn A+index ≥ 20% thời gian trung vị
   và không tệ hơn về chọn sai.

Điều kiện chuyển C (khi review kết luận chuyển): đồng thuận phân loại
độc lập ≥ 85%, không nhóm bãi chứa, charter nhóm chốt trước, folder
nhóm không pom (root pom vẫn liệt kê trực tiếp). Quyết định chuyển là
của chủ dự án; trigger chỉ mở review và ghi số đo vào ADR.

Quy trình thêm module: hỏi architect trước khi triển khai tính
năng/module mới (§9) → sinh bằng `tools/arch/new-module` (tên + tầng +
nhóm index + trách nhiệm một câu; template từ chối tên vi phạm §6) →
dòng index + entry root pom + `package-info.java` cùng diff →
`arch-gate` xanh. Module mới không có dòng index là chưa tồn tại.

## 8. Checklist rename `com.example.spike`

Base package giữ nguyên cho tới khi chủ dự án chốt tên mới; rename là
một đợt cơ học riêng, không gộp tính năng. Đo tại 8c: 1.404 file Java
chứa chuỗi `com.example.spike`, 80 pom chứa tiền tố artifact `spike-`.
Khi rename, rà và đổi đồng bộ:

- [ ] Quyết định riêng, ghi ADR: base package mới; groupId
      (`com.example` hiện tại) đổi hay giữ; artifactId `spike-<module>`
      và jar `spike-app` đổi hay giữ; version giữ nguyên.
- [ ] Thư mục package `com/example/spike/` ở 39 module (main + test)
      và package statement/import/FQCN inline mọi file Java.
- [ ] FQCN string literal + `basePackages` exception handler (§2);
      grep `com.example.spike` và `com/example/spike` toàn cây = 0
      ngoài lịch sử/ADR.
- [ ] Hằng số luật trong `ArchitectureRatchetTest` (SPIKE_PREFIX,
      PORT_CONSUMERS, SHARED_AUTHORING_KIT, POLICY_CONSUMERS) và
      `DependencyGraphTest` (kit, package-literal allowlist, đường dẫn
      package) — đổi cùng diff, baseline số không đổi.
- [ ] `tools/arch/generate-poms.py` (đường dẫn package, groupId,
      artifact prefix) rồi sinh lại pom staging, diff pom chỉ là rename.
- [ ] Seed/migration: class delegate FQCN trong XML seed
      (`processes/`, `cmmn/`, `decisions/`, `eventregistry-seed/`),
      Flyway migration đã chạy không sửa nội dung (chỉ thêm migration
      mới nếu dữ liệu chứa FQCN), `application*.properties`.
- [ ] Dockerfile (tên jar, đường dẫn), README/index/rules, frontend
      nếu có chuỗi package, fixture test (`step7/`).
- [ ] Kiểm chứng: `arch-gate` xanh, differential API so freeze, khởi
      động + migrate DB trống, đếm bean/endpoint không đổi; commit
      rename tách khỏi logic, quét credential trước push như thường.

## 9. Ngoại lệ, ADR và quy trình làm việc

- Ngoại lệ cạnh: một hàng trong `tools/arch/architecture-exceptions.tsv`
  (from, to, lý do, ADR, ngày hết hạn, chủ). Hàng chỉ miễn luật
  tầng/allowlist cho đúng một cạnh đã khai; không miễn acyclic, kernel
  fan-out, cấm →app, hay import↔pom. Quá hạn, thiếu file ADR dưới
  `docs/adr/`, hoặc cạnh không còn vi phạm (stale) đều FAIL. Đích bước
  8: 0 hàng. Ngoại lệ không ADR = vi phạm.
- ADR `docs/adr/NNNN-<slug>.md`: bối cảnh, quyết định, hệ quả, ngày hết
  hạn/xét lại nếu là ngoại lệ. Đổi luật trong tài liệu này, allowlist
  §3, admission §5, trigger §7 đều qua ADR; bất đồng ghi decision log,
  quyết định nền (tầng mới, chuyển C, rename, bật CI) leo thang chủ dự
  án.
- Dev/agent hỏi architect trước khi triển khai tính năng/module mới
  hoặc cạnh dependency mới; hợp đồng đóng băng trước khi dev song song,
  cụm file rời nhau, một integrator giữ root pom/index/baseline.
- Cổng đóng đợt **`arch-gate`** (local/EC2, DL8-6):

  ```bash
  tools/arch/arch-gate
  # = mvn -pl app -am verify -Dtest=ArchitectureRatchetTest,DependencyGraphTest
  #   + tools/arch/check-index --check
  ```

  Integrator bắt buộc chạy khi đóng mỗi đợt việc và ghi output vào báo
  cáo đợt; không chạy = đợt chưa đóng. `--skip-index` chỉ là chạy một
  phần, báo cáo phải ghi PARTIAL. GitHub Actions chưa bật, chờ chủ dự
  án quyết chi phí/quyền; không tự bật, không commit workflow tắt sẵn.
  Khi được duyệt bật, workflow chạy đúng `arch-gate` cộng job full test
  tách riêng, nội dung cổng không đổi. Giới hạn ghi thẳng: chưa có
  Actions thì cổng là quy trình có tên, không phải tự động.
- Probe phá luật của dependency test:
  `tools/arch/probe-dependency-rules.sh` (cạnh ngược tầng, surface
  ngoài allowlist, vòng 2 module, import không khai, import nhờ
  transitive, ngoại lệ quá hạn, FQCN literal — cả bảy phải đỏ). Chạy
  lại khi sửa `DependencyGraphTest` hoặc luật §1–§4.

## Lịch sử sửa

| Ngày | Thay đổi | Căn cứ |
|---|---|---|
| 2026-12-23 | Ban hành: luật tầng/api/allowlist/dependency/admission/tên, charter tăng trưởng + trigger C, checklist rename, arch-gate | step8-design §6–§8, DL8-4/5/6 |
