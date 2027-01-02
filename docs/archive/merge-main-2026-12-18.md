# Hợp nhất main 2026-12-18: Channel/Event AWS test + Work UI

Theo yêu cầu của Olivia: gom phần chat test channel/event với phần Work UI
rồi merge vào `main`, đồng bộ `infra` cùng nội dung.

## Hai chuỗi trước hợp nhất

- Channel/Event: `main` `ee612e2` / `infra` `73b8623` — MSK PASS + đã
  destroy, SQS/SNS PASS, kết quả ở `docs/channel-aws-test-plan.md` mục 8,
  Terraform `infra/terraform/modules/channel-test/` + toggle
  `enable_sqs_sns`/`enable_msk` ở `infra/terraform/envs/dev/`.
- Work UI: `main` `e5ce0bf` / `infra` `61fc6de` — Work shell 3 cột, auto-select,
  detail case/task 8 tab, bỏ UUID thô, review icon sau edit, căn panel list;
  Dashboards tùy biến ở `docs/archive/dashboards-status.md`.

## Đối chiếu

Snapshot push hai chat nối tiếp nhau trên cùng branch nên cây `main` và
`infra` đã chứa cả hai phần; các file khóa của hai phía (channel plan,
channel-test Terraform, envs/dev, backend module, WorkPanel, styles,
DashboardsPanel, dashboards/work-tasks status) giống hệt nhau giữa local,
`main` và `infra` theo blob SHA. Commit hợp nhất này xác nhận trạng thái
gộp đó trên cả hai branch, không ghi đè nội dung phía nào.

## Kiểm chứng lúc hợp nhất

- Frontend vitest 333/333 PASS.
- `terraform fmt -check` cho channel-test/envs-dev/backend PASS.
- Quét credential trên tập file đẩy: 0 hit; không tfstate/backend.hcl/
  tfplan/.env/PNG.
