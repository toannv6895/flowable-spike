-- Core generic GĐ3 (cụm B): biến động chỉ-ghi-thêm + số dư vật
-- chất hoá + rollup duy trì tăng dần + đối soát. Thiết kế:
-- core-gd3-design 01-04. Chỉ profile postgres (Flyway), recordstore
-- JDBC thuần. Không khái niệm miền nghiệp vụ trong schema: đích/
-- trường do định nghĩa loại bản ghi khai.
--
-- Nguồn sự thật: trường biến động = tổng record_movement; trường
-- rollup = tập bản ghi nguồn. balance_state/rollup_state là vật
-- chất hoá vận hành, gương trong record_instance.data + slot là
-- bản sao đọc; đối soát kiểm ba chiều.

-- Biến động chỉ-ghi-thêm: không UPDATE/DELETE ở ứng dụng, trigger
-- chặn cả sửa tay; sửa sai = dòng đảo/điều chỉnh mới.
create table record_movement (
    id               uuid primary key,
    seq              bigserial not null,
    tenant_id        text not null,
    target_record_id uuid not null,
    target_type_key  text not null,
    field_key        text not null,
    delta            numeric(38,10) not null check (delta <> 0),
    balance_before   numeric(38,10) not null,
    balance_after    numeric(38,10) not null,
    kind             text not null check (kind in
                       ('NORMAL','REVERSAL','OPENING','ADJUSTMENT')),
    source_record_id uuid,
    source_type_key  text,
    action_key       text,
    action_version   int,
    execution_id     uuid,
    step_index       int,
    step_ordinal     int,
    reversal_of      uuid references record_movement(id),
    guard_override   boolean not null default false,
    reason           text,
    actor_id         text not null,
    source           text not null check (source in
                       ('ui','api','process','agent','import','migration')),
    effective_at     timestamptz,
    created_at       timestamptz not null,
    check (balance_after = balance_before + delta),
    check ((kind = 'REVERSAL') = (reversal_of is not null)),
    check (not guard_override or (reason is not null and reason <> '')),
    check (kind <> 'ADJUSTMENT'
           or (reason is not null and reason <> ''))
);

create index ix_record_movement_target
    on record_movement (tenant_id, target_record_id, field_key, seq);
create index ix_record_movement_source
    on record_movement (tenant_id, source_record_id, seq)
    where source_record_id is not null;
-- Chống đảo hai lần: DB là trọng tài, không dựa kiểm tra ứng dụng.
create unique index uq_record_movement_one_reversal
    on record_movement (reversal_of) where reversal_of is not null;
-- Một OPENING duy nhất cho mỗi số dư, và phải là dòng đầu chuỗi
-- (kiểm tra đầu chuỗi ở giao thức ghi).
create unique index uq_record_movement_one_opening
    on record_movement (tenant_id, target_record_id, field_key)
    where kind = 'OPENING';
-- Một execution không ghi trùng một bước (lưới sau idempotency GĐ2).
create unique index uq_record_movement_execution_step
    on record_movement (execution_id, step_index, step_ordinal, field_key)
    where execution_id is not null;
create index ix_record_movement_tenant_seq
    on record_movement (tenant_id, seq);
create index ix_record_movement_type_field
    on record_movement (tenant_id, target_type_key, field_key, seq);

create or replace function record_movement_append_only()
    returns trigger language plpgsql as $$
begin
    raise exception 'record_movement is append-only: % denied', tg_op
        using errcode = 'raise_exception';
end $$;

create trigger trg_record_movement_append_only
    before update or delete on record_movement
    for each row execute function record_movement_append_only();

-- Số dư vật chất hoá 1-1 theo (đích, trường). Snapshot biên cứng
-- từ định nghĩa lúc tạo hàng để CHECK theo từng trường diễn đạt
-- được trên bảng dùng chung; đổi biên khi đã có biến động bị
-- validator chặn ở publish.
create table record_balance_state (
    tenant_id         text not null,
    target_record_id  uuid not null,
    target_type_key   text not null,
    field_key         text not null,
    balance           numeric(38,10) not null default 0,
    min_balance       numeric(38,10),
    max_balance       numeric(38,10),
    last_movement_seq bigint,
    version           bigint not null default 1,
    updated_at        timestamptz not null,
    primary key (tenant_id, target_record_id, field_key),
    check (min_balance is null or balance >= min_balance),
    check (max_balance is null or balance <= max_balance)
);

create index ix_record_balance_type_field
    on record_balance_state (tenant_id, target_type_key, field_key, balance);

-- Rollup vật chất hoá 1-1 theo (cha, trường). aux_sum/aux_count
-- duy trì tăng dần cho sum/avg/count và đối soát; value null với
-- avg/min/max trên tập rỗng, 0 với count/sum rỗng.
create table record_rollup_state (
    tenant_id       text not null,
    parent_id       uuid not null,
    parent_type_key text not null,
    field_key       text not null,
    value           numeric(38,10),
    aux_sum         numeric(38,10) not null default 0,
    aux_count       bigint not null default 0,
    version         bigint not null default 1,
    updated_at      timestamptz not null,
    primary key (tenant_id, parent_id, field_key)
);

create index ix_record_rollup_type_field
    on record_rollup_state (tenant_id, parent_type_key, field_key);

-- Đối soát nền: run + finding. Lệch biến động không tự sửa; người
-- vận hành chọn tin biến động / tin số dư, cả hai có audit.
-- Rollup tự sửa dưới khoá kèm finding auto_repaired.
create table record_reconciliation_run (
    id              uuid primary key,
    tenant_id       text not null,
    scope_kind      text not null check (scope_kind in
                      ('movement','rollup')),
    type_key        text not null,
    field_key       text not null,
    status          text not null check (status in
                      ('running','done','failed')),
    watermark_seq   bigint,
    targets_checked bigint not null default 0,
    findings_count  int not null default 0,
    started_at      timestamptz not null,
    finished_at     timestamptz,
    triggered_by    text not null
);

create table record_reconciliation_finding (
    id               uuid primary key,
    run_id           uuid not null
                       references record_reconciliation_run(id),
    tenant_id        text not null,
    target_record_id uuid not null,
    field_key        text not null,
    check_kind       text not null check (check_kind in
                       ('sum_vs_state','mirror_vs_state','chain_break',
                        'bound','reversal_delta','rollup_recompute',
                        'rollup_mirror','rollup_aux')),
    expected         numeric(38,10),
    actual           numeric(38,10),
    diff             numeric(38,10),
    detail           text not null default '',
    resolution       text check (resolution in
                       ('auto_repaired','repaired_trust_movements',
                        'repaired_trust_balance','accepted')),
    resolved_by      text,
    resolved_at      timestamptz,
    created_at       timestamptz not null
);

create index ix_record_reconciliation_finding_run
    on record_reconciliation_finding (tenant_id, run_id, created_at);
