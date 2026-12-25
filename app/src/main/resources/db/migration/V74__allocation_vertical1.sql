-- Lát dọc 1 giữ/xuất/đối chiếu (2026-12-25): pool sort_at cho
-- FIFO/FEFO ở template, batch_id cho giữ xuyên pool, quantity/
-- unit_price cho đối chiếu tách lệch lượng/giá. Idempotent.

alter table allocation_pool add column if not exists sort_at timestamp;

alter table allocation_reservation add column if not exists batch_id varchar(36);

create index if not exists ix_alloc_res_batch on allocation_reservation (tenant_id, batch_id);

alter table allocation_match_document add column if not exists quantity numeric(38,10);

alter table allocation_match_document add column if not exists unit_price numeric(38,10);
