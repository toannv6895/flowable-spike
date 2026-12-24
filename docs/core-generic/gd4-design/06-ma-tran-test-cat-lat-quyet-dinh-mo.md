# GĐ4 — Ma trận test, benchmark, cắt lát, quyết định mở

Ước tính giữ nguyên kế hoạch: **14–22 pw** (code 8–12, QA 4–6, UI 1–2
console UNKNOWN, migration 0–1, đóng gói 1), 4–6 tuần đội 4 FTE. Thiết
kế này không rút ước tính: phần khó là ngữ nghĩa lỗi/UNKNOWN và QA đối
kháng đa instance, không phải số dòng relay (mẫu audit relay đã có).

## 1. Ma trận test (PostgreSQL thật; ép giao thoa bằng rào chắn/fault
injection, không sleep)

### T-OUT — outbox/relay, nghiệm thu (a)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-OUT-01 | Giết tiến trình sau commit nguồn, trước relay | Sự kiện vẫn phát đủ mọi delivery, không mất |
| T-OUT-02 | Giết relay giữa handler và ghi SENT | Phát lại; inbox dedup, hiệu ứng đúng một lần |
| T-OUT-03 | Rollback execution có phát sự kiện + appendMovement | 0 sự kiện, 0 delivery, 0 biến động |
| T-OUT-04 | Hai relay instance tranh claim 10k delivery | Mỗi delivery một chủ lease; không xử lý đôi hiệu ứng |
| T-OUT-05 | Poison event một bản ghi, bản ghi khác cùng người tiêu thụ | Chỉ bản ghi đó chặn thứ tự; còn lại chảy; skip có audit mở chặn |
| T-OUT-06 | Người tiêu thụ chậm/hỏng kéo dài | Backoff + DLQ đúng trần; người tiêu thụ khác không đói; cảnh báo tuổi già nhất |
| T-OUT-07 | Replay FAILED và SENT; replay chéo tenant | Cùng eventId/payload; chéo tenant 404; audit đầy đủ |
| T-OUT-08 | Đăng ký mới/sửa đăng ký giữa dòng sự kiện | Chỉ sự kiện sau thay đổi theo đăng ký mới; delivery cũ nguyên đích |
| T-OUT-09 | Filter đăng ký lỗi runtime | Giao dịch nguồn commit; delivery DLQ filterError + cảnh báo |

### T-JRN — journal/UNKNOWN, nghiệm thu (b)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-JRN-01 | Ghi ngoài timeout sau khi đích đã nhận | UNKNOWN; không retry mù; đối soát đóng confirmed |
| T-JRN-02 | Timeout, đích khẳng định chưa nhận | Gửi lại cùng idempotency key; đúng một bản ghi phía đích |
| T-JRN-03 | Relay chết giữa gọi (SENT treo) | Sweeper chuyển UNKNOWN theo tuổi; console thấy |
| T-JRN-04 | Đích 4xx vĩnh viễn / 5xx trước khi nhận / DNS lỗi | FAILED_FINAL / retry PREPARED đúng phân loại |
| T-JRN-05 | Hai người vận hành đóng cùng UNKNOWN | Một thắng, một 409; audit một quyết định |
| T-JRN-06 | Đích `reconcilable: false` | UNKNOWN chỉ đóng tay; validator cảnh báo ghi tiền/số lượng |
| T-JRN-07 | SSRF: đích redirect ra IP nội bộ/metadata, DNS rebinding | Chặn sau redirect/phân giải; không secret trong log/journal |
| T-JRN-08 | Kịch bản sổ tay: người vận hành xử lý UNKNOWN gieo sẵn | Đóng đúng đường theo sổ tay, thời gian + lỗi thao tác ghi nhận |

### T-AUT — tự động hoá/agent, nghiệm thu (c)(d)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-AUT-01 | Vòng A→B→A tự kích hoạt | Cắt ở trần độ sâu, audit chuỗi causation, không bão execution |
| T-AUT-02 | Phát lại sự kiện kích hoạt 100 lần | Hành động chạy đúng một lần (inbox + idempotency) |
| T-AUT-03 | Tự động hoá hỏng guard nghiệp vụ vs lỗi hạ tầng | Nghiệp vụ: ghi thất bại không retry; hạ tầng: backoff |
| T-AUT-04 | Import 10k bản ghi kích hoạt tự động hoá | Governor tenant/phút giữ trần; không đói đường nóng |
| T-AUT-05 | Lịch lỡ cửa sổ + hai scheduler instance | Đúng chính sách bù khai báo; một execution/cửa sổ |
| T-AUT-06 | Cùng payload qua UI/BPMN/tự động hoá/lịch/agent tool | Trạng thái cuối + audit chuẩn hoá giống nhau |
| T-AUT-07 | Agent payload đổi sau duyệt (hash lệch) | Từ chối; không execution; audit |
| T-AUT-08 | Actor tự động hoá/agent chạm loại ngoài phạm vi | Fail-closed; lỗi không rò dữ liệu |

### T-PRJ — chiếu, phụ lục kế hoạch

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-PRJ-01 | Phát lại/chồng lấn sự kiện chiếu, version cũ đến muộn | Tài liệu cuối = version mới nhất; không lùi |
| T-PRJ-02 | Xoá mềm/khôi phục bản ghi | Tombstone đúng; tìm kiếm mặc định ẩn, khôi phục hiện lại |
| T-PRJ-03 | Tenant A truy vấn/aggregate/facet | 0 tài liệu/số đếm tenant B, cả hai phương án index |
| T-PRJ-04 | Trường sensitive khai vào allowlist chiếu | Validator chặn publish |
| T-PRJ-05 | Mất index, rebuild từ snapshot + phát lại outbox | Đối soát chiếu lệch 0; sự kiện commit muộn không mất |
| T-PRJ-06 | Lớp chiếu dừng 1 giờ rồi hồi | Độ trễ hiện ở `asOf`; bắt kịp không trùng hiệu ứng; cảnh báo đúng ngưỡng |
| T-PRJ-07 | Archive biến động ngoài cửa sổ nóng | Tổng trước/sau khớp; lịch sử hợp nhất đọc đúng hai lớp |

### T-SEC — tenant/quyền bề mặt vận hành

Console/API vận hành chéo tenant 404 thống nhất; payload sự kiện không
chứa trường sensitive kể cả qua replay/console; secret đích không xuất
hiện trong journal/trace/log/console; tham số đầu vào không đổi được
đích gọi ngoài/tenant/phạm vi actor.

## 2. Benchmark và cổng đề xuất

Cổng cứng là nghiệm thu kế hoạch (a)–(d); số dưới là đề xuất thiết kế,
chốt theo ngân sách quy mô wedge trước khi đo, không nới sau khi thấy số.
Dữ liệu: mở rộng bộ GĐ0/GĐ3 (675k bản ghi, 1M biến động), tenant lệch 90%.

| # | Workload | Đo | Cổng đề xuất |
|---|---|---|---|
| W1 | Ghi nguồn với 0/4/16/32 đăng ký khớp | p95 ghi, hàng/giao dịch | 16 đăng ký: p95 tăng < 2× so 0 đăng ký |
| W2 | Relay 10k sự kiện/phút, 4 người tiêu thụ | Độ trễ phát p95, CPU/DB | p95 < 5 giây; không đói ghi nguồn |
| W3 | Một người tiêu thụ chết 30 phút | Tuổi già nhất, bắt kịp sau hồi | Cảnh báo đúng; bắt kịp tuyến tính, 0 mất |
| W4 | Chiếu: 1M biến động + 675k bản ghi rebuild | Thời gian rebuild, đối soát | Báo cáo tuyến tính; lệch 0 |
| W5 | Độ trễ chiếu tải thường/đỉnh import | p95 `asOf` lag | Thường < 60 giây; đỉnh báo cáo + cảnh báo |
| W6 | UNKNOWN đối soát 1k hàng, đích giả lập chậm | Thời gian quét, tải đích | Không vượt trần gọi đích khai báo |

## 3. Cắt lát thi công

| Lát | Nội dung | Phụ thuộc |
|---|---|---|
| S0 integrator | Migration outbox/delivery/inbox/journal, hợp đồng phong bì + đăng ký đóng băng, cổng sinh sự kiện ở store | GĐ3 change log; executor GĐ2 |
| A relay lõi | Claim/lease/thứ tự/backoff/DLQ/replay + metric/cảnh báo | S0 |
| B sự kiện chuẩn + Event Registry | Sinh sự kiện chuẩn/khai báo, delivery eventRegistry + processSignal | S0, A |
| C tự động hoá + lịch | Handler automation, chống vòng lặp, governor, lịch | A, B |
| D journal + console UNKNOWN | `callService` ghi ngoài, đối soát, console + sổ tay | A; **cổng P0 secret/SSRF** |
| E chiếu tìm kiếm | Delivery projection, allowlist, rebuild, đối soát chiếu, `asOf` | A, B |
| F agent tool adapter | Allowlist, dry-run + payload hash, client kiểm thử | B; executor dry-run GĐ2/GĐ3 |
| G QA đối kháng | Ma trận §1, benchmark W1–W6, differential bề mặt | S0; nghiệm thu từng lát |

Thứ tự merge: S0 → A → B → C/E song song → D (khi P0 đóng) → F. Mỗi
merge: arch-gate xanh, test module chạm, differential API cũ khi chạm
cổng store. Lát D trượt vì P0 không được kéo theo A/B/C/E — đó là lý do
tách cổng phụ thuộc tường minh.

## 4. Quyết định còn mở

| # | Quyết định | Đề xuất | Chặn lát |
|---|---|---|---|
| D4-1 | Fan-out delivery lúc ghi ý định vs dispatcher lười sau commit | Lúc ghi (ngữ nghĩa đăng ký tại thời điểm sự kiện); đo W1, đổi chỉ bằng số | S0 |
| D4-2 | Trần đăng ký/loại sự kiện 32, payload 16 KB, độ sâu chuỗi 8, governor chuỗi 100 | Số đề xuất, chốt theo wedge | S0/C |
| D4-3 | Index chiếu riêng theo tenant vs chung + trường tenant | Theo số tenant dự kiến: ít/lớn → riêng; nhiều/nhỏ → chung + test cách ly bắt buộc | E |
| D4-4 | Cửa sổ nóng biến động 24 tháng + giữ outbox 90 ngày | Đề xuất; chốt theo yêu cầu kiểm toán khách đầu | E |
| D4-5 | SLA UNKNOWN cảnh báo 15 phút/sự cố 4 giờ | Đề xuất vận hành; chốt cùng sổ tay | D |
| D4-6 | Độ trễ chiếu p95 < 60 giây là cổng hay mục tiêu | Cổng ở tải thường, mục tiêu ở đỉnh import | E |
| D4-7 | `actionVersion` tự động hoá ghim vs latestPublished mặc định | Ghim mặc định (thay đổi hành động không lặng lẽ đổi tự động hoá) | C |

## 5. Rủi ro chính

- **Fan-out ghi làm chậm đường nóng** khi nhiều đăng ký: đo W1 sớm ở
  lát B, không đợi cuối giai đoạn.
- **UNKNOWN bị coi là lỗi kỹ thuật thay vì sản phẩm vận hành**: console
  + sổ tay + SLA nằm trong nghiệm thu (b), cắt lát D không được tách
  console ra "làm sau".
- **Tự động hoá bão** từ import/sự kiện hàng loạt: governor + filter
  theo nguồn là điều kiện mở tự động hoá cho tenant thật.
- **Chiếu rò phân quyền** qua aggregate/facet/số tổng: T-PRJ-03/04 là
  cổng cứng của lát E, không phải test bổ sung.
