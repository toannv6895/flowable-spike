-- Core generic GĐ2 (finding F-01): lát 1 ghi change log op
-- 'transitioned' nhưng constraint V32 chỉ cho
-- created/updated/deleted/restored -> mọi transition rollback trên
-- PostgreSQL thật. Tên constraint xác nhận trên PG 17 thật:
-- record_change_log_op_check. Nới constraint + cột nối execution
-- (executor ghi execution_id/status_from/status_to cùng giao dịch).
alter table record_change_log
    drop constraint if exists record_change_log_op_check;
alter table record_change_log
    add constraint record_change_log_op_check
    check (op in ('created', 'updated', 'deleted', 'restored',
                  'transitioned'));
alter table record_change_log
    add column if not exists execution_id uuid,
    add column if not exists status_from text,
    add column if not exists status_to text;
create index if not exists ix_record_change_log_execution
    on record_change_log (tenant_id, execution_id)
    where execution_id is not null;
