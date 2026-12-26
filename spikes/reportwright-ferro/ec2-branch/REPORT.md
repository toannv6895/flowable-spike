# EC2 branch spike ReportWright/Ferro — REPORT

- **Trạng thái: DONE** (2026-12-26 14:37 ICT / 07:37 UTC)
- EC2: `i-0671802598c73e408` (m6i.2xlarge, ap-southeast-1c, tag `flowable-report-20261226`), SSM Online, thao tác qua SSM boto3 (`~/workspace/.venv-aws/bin/python`), không in secret.
- Repo: `toannv6895/flowable-spike`, origin SSH `git@github.com:toannv6895/flowable-spike.git` (deploy key có sẵn, `ls-remote`/push chạy được dưới `ec2-user`).

## Kết quả

| Hạng mục | Giá trị |
|---|---|
| Branch spike | `spike-reportwright-ferro-20261226` (local + remote) |
| Worktree riêng | `/home/ec2-user/work/spike-reportwright-ferro` |
| Base | `origin/main` = `0f0e777ce9916e422c8eaa656c5c21cf312f4d35` (verify live bằng `ls-remote` trước và sau khi push, không đổi) |
| Commit placeholder | `9fa06734c811baf0c1c411127972cb9770a99260` — `spike(report): placeholder ReportWright/Ferro spike branch` |
| Author/committer | `toannv6895 <ec2@flowable.local>` |
| File duy nhất trong commit | `spikes/reportwright-ferro/README.md` (9 dòng, placeholder; không sửa code production) |
| Push | 1 refspec duy nhất `HEAD:refs/heads/spike-reportwright-ferro-20261226` → `[new branch]` |
| Verify | `ls-remote`: `refs/heads/main = 0f0e777c…`, `refs/heads/spike-reportwright-ferro-20261226 = 9fa06734…` (= HEAD local); worktree spike sạch (dirty=0) |
| Merge production | Không. Pure spike, không tạo PR. |

## Trạng thái EC2 khi kiểm tra (chỉ đọc trước khi tạo)

- Disk `/`: 100G, trống 90G (11% dùng); RAM 30Gi, available ~26Gi; load ~0.4–0.6. Không git lock nào trong `.git` chung.
- Process nặng đang chạy (đội khác, không chạm):
  - `java … --server.port=8080` + vite preview :5173, cwd `/home/ec2-user/work/flowable-spike` (chạy ~6h33).
  - Đội header-fix: `java … --server.port=18080` + vite preview :15173 + Playwright chromium + `node e2e-tmp.mjs`, cwd `/home/ec2-user/work/report-header-wrap` — đang chạy E2E thật tại thời điểm kiểm tra.
- Worktrees (chung 1 `.git` tại `/home/ec2-user/work/flowable-spike`):

  | Worktree | Branch | HEAD | Dirty |
  |---|---|---|---|
  | `flowable-spike` | `report-weasy-anchor-20261226` | `76fe61a6` | 0 |
  | `report-group-itemname-integrator` | `main` | `64d1001f` | 0 |
  | `report-header-wrap` | `report-header-wrap-20261226` | `64d1001f` | 34 → 33* |
  | `report-group-itemname-be` / `-fe` | `report-group-itemname-20261226` / `…-fe-20261226` | `4d893e83` / `95e58040` | 0 / 0 |
  | `report-ir-integrator`, `report-ir-slice-a…e`, `report-jasper-deep` | `report-ir-*`, `report-jasper-flow-ir-20261226` | `11780e58`, `e930e086`, `5cb6a684`, `991a0baf`, `1629cee3`, `bcbc3f88`, `1b31f112` | 0 |

  \* Số dirty của `report-header-wrap` tự giảm 34→33 trong lúc đội đó chạy E2E (script của họ tự xoá `e2e-tmp.mjs`); branch/HEAD của cây đó không đổi, việc này không chạm vào cây đó.
- Local `main` = `64d1001f`, ahead 7 so với `origin/main` `0f0e777c` (đúng context được giao) — **không** push/đụng vào local main; branch spike rẽ từ đúng `origin/main` đã verify, không fetch ghi đè ref chung.
- Branch đích chưa tồn tại local/remote và thư mục worktree đích chưa có trước khi tạo (guard kiểm lại ngay trong script tạo: remote main phải bằng base, target phải vắng mặt, không lock — sai bất kỳ điều kiện nào là abort BLOCKED, không ghi gì).

## Quét credential trước push

- Phạm vi: toàn bộ delta sẽ push so với `origin/main` = đúng 1 file staged `spikes/reportwright-ferro/README.md`.
- Kiểm tên file credential-like (`.env`, `credentials*`, `*secret*`, `*.pem`, `*.key`, `id_rsa*`): không có.
- Kiểm nội dung dòng thêm mới (private-key header, `AKIA…`, `ghp_…`, `github_pat_…`, `xox…`, `password/secret/api-key/token = …`): sạch.
- Diff staged đã in ra kiểm mắt trước commit; chỉ là README placeholder.

## Không làm / lưu ý

- Không build/test (commit chỉ là README placeholder; máy đang có đội khác chạy E2E).
- Không merge vào `main`, không tạo PR, không sửa cây/branch/process của đội khác, không restart service nào.
- Đội spike làm tiếp trong `/home/ec2-user/work/spike-reportwright-ferro` trên branch `spike-reportwright-ferro-20261226`; lưu ý base `0f0e777c` cũ hơn local main `64d1001f` (7 commit chưa lên origin) — nếu spike cần code mới nhất của local main thì cần quyết định riêng, không tự rebase/merge trong nhiệm vụ này.
