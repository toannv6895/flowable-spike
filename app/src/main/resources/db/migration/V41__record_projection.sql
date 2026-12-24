create extension if not exists pg_trgm;

-- Core generic GĐ4 (Dev C), integrator đánh số V41: lớp chiếu tìm kiếm/lịch sử rebuildable.
-- Nguồn sự thật là PostgreSQL (record_instance/record_change_log/
-- record_movement); các bảng dưới đây là chiếu suy ra, xoá và dựng
-- lại được từ nguồn. Consumer đọc change log + movement theo thứ tự
-- seq (mầm outbox GĐ1), dedup theo (tenant_id, event_id) — khoá
-- inbox kèm tenant (QA GĐ4 F12). Trường nhạy cảm/suy diễn từ trường
-- nhạy cảm (taint, F9) không vào chiếu; chính sách hiện tại lọc cả
-- lúc đọc và job khử nhạy cảm hồi tố quét chiếu (F10). asOf là mốc
-- liên tục: cursor không nhảy qua sự kiện kẹt (F11).
create table record_projection_doc (
    tenant_id    text not null,
    type_key     text not null,
    record_id    uuid not null,
    row_version  bigint not null,
    status       text not null,
    deleted      boolean not null default false,
    fields       jsonb not null default '{}'::jsonb,
    search_text  text not null default '',
    updated_at   timestamptz not null,
    projected_at timestamptz not null,
    primary key (tenant_id, type_key, record_id)
);
create index ix_record_projection_doc_list
    on record_projection_doc (tenant_id, type_key, status, updated_at desc)
    where not deleted;
create index ix_record_projection_doc_search
    on record_projection_doc using gin (search_text gin_trgm_ops);

create table record_projection_history (
    tenant_id      text not null,
    event_id       text not null,
    seq            bigint not null,
    record_id      uuid not null,
    type_key       text not null,
    op             text not null,
    actor_id       text not null,
    changed_fields jsonb not null default '[]'::jsonb,
    payload        jsonb not null default '{}'::jsonb,
    at             timestamptz not null,
    primary key (tenant_id, event_id)
);
create index ix_record_projection_history_record
    on record_projection_history (tenant_id, record_id, at desc);

create table record_projection_movement (
    tenant_id        text not null,
    movement_id      uuid not null,
    seq              bigint not null,
    target_record_id uuid not null,
    target_type_key  text not null,
    field_key        text not null,
    delta            numeric(38,10) not null,
    balance_after    numeric(38,10) not null,
    kind             text not null,
    reason           text,
    actor_id         text not null,
    at               timestamptz not null,
    primary key (tenant_id, movement_id)
);
create index ix_record_projection_movement_target
    on record_projection_movement (tenant_id, target_record_id, at desc);

create table record_projection_inbox (
    tenant_id  text not null,
    event_id   text not null,
    applied_at timestamptz not null,
    primary key (tenant_id, event_id)
);

create table record_projection_cursor (
    consumer_key   text primary key,
    change_seq     bigint not null default 0,
    movement_seq   bigint not null default 0,
    change_as_of   timestamptz,
    movement_as_of timestamptz,
    updated_at     timestamptz not null
);

-- Sự kiện kẹt (poison): cursor dừng trước nó, asOf không nhảy qua;
-- quản trị bỏ qua tường minh có audit mới đi tiếp (F11).
create table record_projection_failure (
    tenant_id       text not null,
    event_id        text not null,
    source          text not null check (source in ('change','movement')),
    seq             bigint not null,
    error           text not null,
    attempts        int not null default 1,
    first_failed_at timestamptz not null,
    last_failed_at  timestamptz not null,
    primary key (tenant_id, event_id)
);

-- Audit vận hành chiếu: rebuild / khử nhạy cảm / bỏ qua sự kiện kẹt.
create table record_projection_admin_run (
    id          uuid primary key,
    kind        text not null check (kind in
                    ('rebuild','desensitize','skip_failure')),
    tenant_id   text,
    status      text not null check (status in ('running','done','failed')),
    counts      jsonb not null default '{}'::jsonb,
    actor_id    text not null,
    started_at  timestamptz not null,
    finished_at timestamptz
);

-- Sự kiện kẹt đã bỏ qua tường minh: rebuild không được hồi sinh
-- nó thành poison lần nữa.
create table record_projection_skip (
    tenant_id text not null,
    event_id  text not null,
    actor_id  text not null,
    at        timestamptz not null,
    primary key (tenant_id, event_id)
);
