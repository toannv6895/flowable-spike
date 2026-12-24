# GĐ4 — Tự động hoá sự kiện/lịch → hành động và hợp đồng agent tool

Neo: kế hoạch §3.6 (tự động hoá chống vòng lặp: trần độ sâu chuỗi, dedup
theo nguồn), §4 GĐ4 (hợp đồng agent tool, không agent runtime), nghiệm
thu (c) vòng lặp cắt ở trần có audit, (d) cùng payload mọi bề mặt cùng
kết quả/audit/idempotency.

## 1. Tự động hoá sự kiện → hành động

Định nghĩa tự động hoá (dữ liệu cấu hình có version, publish như hành
động):

```jsonc
{
  "automationKey": "leave-approved-notify",
  "trigger": { "eventTypes": ["record.transitioned"],
               "filter": "$event.aggregate.typeKey == 'leaveRequest'" },
  "actionKey": "notifyManager", "actionVersion": "pinned|latestPublished",
  "inputMapping": { "leaveId": "$event.aggregate.id" },
  "actor": { "kind": "automation", "scope": "declared" },
  "enabled": true
}
```

Ngữ nghĩa đóng băng:

- Delivery `automation` → handler nạp định nghĩa tại thời điểm xử lý
  (version ghim nếu khai), dựng input từ phong bì, gọi executor GĐ2 với
  **idempotency key = `eventId + automationKey`** và inbox ghi cùng
  giao dịch execution: phát lại sự kiện không chạy hành động hai lần
  (E5, `02` §4).
- Actor tự động hoá có danh tính riêng có tên + phạm vi dữ liệu khai
  báo, giao nhau fail-closed với sàn loại như mọi bề mặt (ADR-0003 ở
  GĐ2); không mượn quyền người gây sự kiện gốc, không quyền hệ thống vô
  hạn. Sự kiện gốc do ai gây nằm ở causation, không cấp quyền.
- Hành động tự động hoá hỏng guard nghiệp vụ (vd tồn không đủ): execution
  ghi thất bại có mã lỗi, delivery coi là đã xử lý (không retry vô hạn
  lỗi nghiệp vụ); lỗi hạ tầng tạm thời mới retry theo backoff delivery.
  Phân biệt hai lớp lỗi này là điều khoản hợp đồng handler, test riêng.
  Tự động hoá hỏng hiện ở console vận hành theo automationKey + tỉ lệ
  hỏng, không nuốt im lặng.
- Input mapping chỉ đọc phong bì + tra cứu qua phạm vi actor; tham số
  không mở rộng phạm vi dữ liệu (cùng luật GĐ2/GĐ3).

## 2. Chống vòng lặp và governor chuỗi

Chuỗi nhân quả: sự kiện gốc `depth=0`; execution do tự động hoá chạy
sinh sự kiện `depth = depth gốc + 1`, `causationId` = sự kiện kích hoạt,
`correlationId` giữ nguyên. Ba lưới độc lập:

1. **Trần độ sâu** mặc định 8 (cấu hình tenant, trần cứng 32): sự kiện
   vượt trần vẫn ghi outbox + delivery, nhưng handler tự động hoá từ
   chối chạy, ghi audit `AUTOMATION_DEPTH_EXCEEDED` kèm chuỗi causation
   đầy đủ, delivery FAILED vĩnh viễn. Cắt vòng là sự kiện vận hành nhìn
   thấy được, không phải bỏ qua im lặng — nghiệm thu (c).
2. **Dedup theo nguồn**: inbox theo (automationKey, eventId) chặn chạy
   lại cùng sự kiện; thêm dedup cửa sổ theo (automationKey, aggregate,
   eventType) tuỳ khai cho tự động hoá nhạy trùng (vd thông báo) — mặc
   định tắt, vì dedup cửa sổ có thể nuốt thay đổi thật.
3. **Governor ngân sách chuỗi**: trần execution tự động hoá theo
   correlationId (mặc định 100) và theo tenant/phút (chống bão sự kiện
   import hàng loạt kích hoạt tự động hoá); vượt trần → delivery chờ
   (backoff dài) chứ không FAILED, kèm metric + cảnh báo; import hàng
   loạt khai `actor.source=import` để tự động hoá chọn lọc bỏ qua theo
   filter tường minh, không tắt ngầm toàn cục.

Validator publish tự động hoá cảnh báo vòng tĩnh phát hiện được (hành
động A phát sự kiện kích hoạt tự động hoá chạy hành động B phát sự kiện
kích hoạt lại A) — cảnh báo, không chặn, vì vòng có điều kiện dừng
nghiệp vụ là hợp lệ; trần độ sâu là lưới runtime.

## 3. Lịch → hành động

Lịch là nguồn kích hoạt thứ hai, cùng đường executor: định nghĩa lịch
(cron theo múi giờ tenant, hành động, input hằng/mapping theo ngày)
sinh execution với idempotency key = `scheduleKey + cửa sổ thời gian
danh nghĩa` — chạy lại/nhiều instance scheduler không chạy hai lần một
cửa sổ; lỡ cửa sổ (hệ thống dừng) chính sách khai tường minh: bỏ qua,
chạy bù một lần gần nhất, hoặc chạy bù mọi cửa sổ lỡ có trần. Actor
lịch có danh tính + phạm vi như actor tự động hoá. Lịch không phải
cron hệ điều hành gọi API vòng ngoài phân quyền.

## 4. Hợp đồng agent tool (chỉ hợp đồng + adapter tối thiểu)

Đúng phạm vi kế hoạch: không agent runtime, không MCP ở GĐ4. Adapter
tối thiểu chứng minh hợp đồng chạy được bằng một client kiểm thử.

- Tool = hành động đã publish nằm trong allowlist theo tenant/agent
  profile; schema tool sinh từ định nghĩa hành động (input có kiểu,
  mô tả), không tool ghi tự do, không tool sửa bản ghi trực tiếp.
- Payload đóng băng + hash: agent đề xuất payload → hệ thống trả bản
  xem trước (dry-run executor) + `payloadHash` → thực thi chỉ nhận đúng
  payload khớp hash đã duyệt theo chính sách (tự động với hành động rủi
  ro thấp khai báo, người duyệt với còn lại — chính sách là cấu hình,
  cơ chế hash là core). Payload đổi sau duyệt = hash lệch = từ chối.
- Idempotency key = tool-call id của agent; actor agent có danh tính +
  phạm vi khai báo, giao nhau fail-closed như mọi bề mặt; trace ghi
  agent profile, hash, người duyệt nếu có.
- Kết quả trả agent là kết quả execution đã khử nhạy cảm theo quyền
  trường; lỗi guard trả mã + thông điệp nghiệp vụ, không lộ số dư ngoài
  quyền (cùng luật `01` GĐ3 §5).

## 5. Cùng payload mọi bề mặt (nghiệm thu d)

Nút bấm UI, BPMN, tự động hoá, lịch, agent tool cùng gọi executor với
cùng định nghĩa hành động: khác biệt duy nhất được phép là hợp đồng
adapter khai tường minh — nguồn idempotency key, actor/phạm vi, ngữ cảnh
xác thực, cách trình bày lỗi. Kết quả dữ liệu, audit, biến động, sự kiện
sinh ra phải giống nhau với cùng input + cùng trạng thái đầu; bộ test
differential bề mặt ở `06` chạy cùng kịch bản qua năm bề mặt và so
trạng thái cuối + audit chuẩn hoá (bỏ id/thời gian). Lệch bề mặt là lỗi
cổng, không phải "đặc thù bề mặt" trừ khi khai trong hợp đồng adapter
trước.
