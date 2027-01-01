# Prod deploy runbook (Robert L65) — KHÔNG deploy prod khi chưa có lệnh

Trạng thái: runbook + dry-run (`ci/deploy-dry-run.py`). Deploy prod
thật, chi tiêu cloud, cắt DNS/traffic: cần Toàn chốt từng lần.

## Điều kiện tiên quyết
1. Branch đã merge theo gate finished-in-full; head đóng băng ghi rõ.
2. `TEST_TIER=release ci/pipeline.sh` PASS trên EC2 (không hạ cấp).
3. SBOM + vuln-scan report của đúng head đó; exception còn hạn.
4. Backup mốc gần nhất + restore drill trên schema hiện hành PASS
   (docs/backup-restore-runbook.md).
5. Env prod đủ theo docs/config-and-secrets-runbook.md inventory;
   ProdConfigGuard fail-closed nếu thiếu (OIDC, KEK secret://,
   AUDIT_DIFF_HMAC_KEY, datasource).
6. Image digest-pin; tag bất biến theo release id, không `latest`.

## Dry-run (chạy được ngay, không chạm prod)
`python3 ci/deploy-dry-run.py --release <id> --head <sha>` kiểm:
pipeline manifest/release.json tồn tại, SHA256SUMS khớp, profile
prod guards, env inventory không drift, bundle budget PASS.
Exit 0 = sẵn sàng xin duyệt; không tự deploy.

## Deploy (sau khi Toàn duyệt, ghi lại từng bước + thời gian)
1. Chụp mốc backup (DB + attachment + KEK version) trước deploy.
2. Deploy backend image digest mới vào staging, health UP, smoke
   login OIDC + 1 luồng nghiệp vụ chính.
3. Frontend build đúng head, bundle budget PASS, deploy static
   với cache-control immutable cho assets có hash.
4. Cắt traffic theo cơ chế hạ tầng đã chốt (ECS service update /
   ALB target group), theo dõi 5xx + audit_write_failures_total +
   Hikari saturation 30 phút (rules.yml).
5. Rollback: quay image digest cũ + frontend bản cũ; DB migration
   chỉ tiến (Flyway) nên rollback app phải tương thích schema mới
   — kiểm ở staging trước, không downgrade DB.
6. Ghi biên bản: head, digest, mốc backup, người duyệt, kết quả
   smoke, số đo sau deploy.

## Cấm
- Deploy từ máy dev không qua pipeline release tier.
- Sửa tay DB prod để "fix nhanh" không qua migration.
- Tắt ProdConfigGuard / đổi profile về dev trên prod.
