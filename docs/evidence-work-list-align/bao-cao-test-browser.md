# Work list align — browser test 2026-12-18

Đối chiếu ảnh demo Enterprise với local: cột danh sách lệch vì refresh rớt
xuống hàng riêng (`.row` wrap + Input 100%), chip filter wrap 2 hàng,
chevron tràn phải, card hụt 2px, Sort chevron rớt dưới nhãn.

Fix: search + refresh một hàng nowrap; chip For me/Created by me/Open một
hàng, Unassigned vào dropdown chevron như demo; Sort by native select
62% thẳng trái; card width 100% padding đều, selected viền xanh + inset
shadow, tiêu đề/meta/Open thẳng cột trái, icon edit/review 28px ở chân card.

Đo bounding box 1440 (Work và Tasks): search x=254 w=280, refresh x=542
cùng hàng; chips y bằng nhau, chevron right=574 khớp mép phải cột;
card x=254 right=574 w=320, title/meta x=269.

Kết quả: 12/12 PASS, pageerror 0, mobile 390 scrollWidth=390,
vitest 333/333, build OK.
