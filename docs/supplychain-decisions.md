# Supply-chain decisions pack (Robert L55/L56/L57, T5 2027-01-01)

Status labels: done = chạy thật có số; decision = cần Toàn chốt,
không tự chốt policy.

## Đã chạy thật (done)
- SBOM CycloneDX 1.5: `ci/supplychain-gate.py . --sbom sbom.json
  --maven-list <mvn dependency:list>` — đo 2027-01-01: 527 npm +
  456 Maven = 983 components.
- Vuln scan: `ci/vuln-scan.py` (npm audit). Đo thật: prod deps
  0 vuln; dev 2 critical (vitest/tinypool) + 2 high (jsdom/parse5)
  + 5 moderate; exception có hạn trong `ci/vuln-exceptions.json`
  tới 2027-04-01. Update gate: npm outdated 23 gói, 14 major
  (vite/vitest/typescript/storybook...), liệt kê trong report.
- Pinning (L56): package.json exact version (10 range ^ đã pin theo
  lockfile), engines node >=20.20.2 <21 + frontend/.nvmrc,
  Dockerfile digest-pin cả 2 stage, gate chặn range/digest thiếu.
  Maven: enforcer Java [21,) + banDuplicatePomDependencyVersions;
  version trực tiếp quản ở root pom dependencyManagement.

## Adopt-vs-build (tham khảo trước khi tự tạo)
- Syft (SBOM) + Grype (vuln scan), Apache-2.0, Anchore, maintained:
  adopt được cho cả Maven+npm+image trong một tool; chi phí: thêm
  binary vào mọi máy dev/EC2 + cập nhật vuln DB. Chưa adopt vì
  gate hiện tại dùng npm audit + dependency:list không thêm binary.
- CycloneDX Maven plugin (Apache-2.0): SBOM Maven chuẩn hơn parse
  dependency:list; thêm plugin vào build.
- OWASP dependency-check (Apache-2.0): scan Maven advisory, DB NVD
  nặng, chậm; Grype nhẹ hơn.
- Khuyến nghị: adopt Syft+Grype ở pipeline EC2 (không bắt máy dev),
  giữ gate local hiện tại làm floor.

## Cần Toàn chốt (decision, chưa tự chốt)
1. LGPL: Hibernate ORM (LGPL-2.1-or-later) + JBoss Logging
   (Apache-2.0) là dependency runtime; Flowable (Apache-2.0),
   JasperReports (LGPL-3.0) nếu còn trong cây. Phân phối dạng
   SaaS/nội bộ khác phân phối binary cho khách: cần chốt mô hình
   phân phối + nghĩa vụ relink/source offer trước khi bán bản đóng.
   npm tree hiện tại: license allowlist PASS (không LGPL/GPL).
2. Signing/SLSA: pipeline đã có SHA256SUMS + release.json +
   provenance manifest (ci/pipeline.sh artifact stage). Chưa có
   chữ ký mật mã (cosign/Sigstore, Apache-2.0) hay SLSA provenance
   attestation: cần chốt khóa ký ở đâu (KMS/Sigstore keyless),
   ai giữ, verify ở deploy thế nào. Dry-run: SHA256SUMS verify
   chạy trong artifact-verify stage.
3. Exception dev vuln tới 2027-04-01: duyệt gia hạn hay lên lịch
   vitest 4 + jsdom major (breaking, cần sửa test suite).
4. ~~Maven advisory scan tool~~ Đã chốt + chạy 2027-01-02 (L55):
   Trivy 0.77.0 pin + sha256 verify (tránh bản compromise
   0.69.4-0.69.6) quét CycloneDX SBOM Maven offline, OSV-Scanner
   2.8.1 offline cross-check khớp 51/51 advisory; OWASP
   Dependency-Check loại (NVD API key + CPE noise). Gate:
   `ci/maven-vuln-gate.py` (đỏ khi critical/high ngoài exception
   còn hạn trong `ci/maven-vuln-exceptions.json`), cách chạy trong
   docstring của script. Quét đầu: 458 Maven component (tổng SBOM
   985 = 527 npm + 458 Maven; số cũ 983), 51 advisory
   (10 critical/14 high/25 medium/2 low, 17 package) -> pin bản vá
   trong root pom + `tools/arch/generate-poms.py` FORCED_MANAGED
   (tomcat 11.0.29, kafka 4.3.2, httpclient5 5.6.4/httpcore5
   5.4.3, camel 4.8.5, opentelemetry 1.67.0, amqp-client 5.37.0,
   lz4 1.11.4, snappy 1.1.10.9, bouncycastle 1.85, guava
   33.8.0-jre, commons-configuration2 2.15.0, artemis 2.52.0 cả
   hai groupId vì BOM/groupId đổi ở 2.50), quét lại về 0, exception
   rỗng. Lưu ý: staging-poms của generate-poms.py đang drift so
   với pom đã place (thiếu DynamicJasper hand-edit, module ledger)
   nên không `--place` toàn bộ; pin áp cả generator lẫn pom.xml.
