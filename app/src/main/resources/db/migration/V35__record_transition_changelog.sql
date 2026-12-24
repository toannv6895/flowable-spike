-- GĐ2 lát 1: transition ghi change log op 'transitioned' cùng giao
-- dịch chiếm trạng thái, nhưng check constraint V32 chỉ có bốn op
-- GĐ1 — transition trên PostgreSQL thật luôn vỡ 23514 và rollback
-- (bắt được ở QA đối kháng đóng blocked GĐ1, 2026-12-24). Mở rộng
-- constraint, không đổi dữ liệu cũ.
alter table record_change_log
    drop constraint record_change_log_op_check;
alter table record_change_log
    add constraint record_change_log_op_check
        check (op in ('created', 'updated', 'deleted', 'restored',
                      'transitioned'));
