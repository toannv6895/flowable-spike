-- Core generic GĐ1 lát E (integrator, gd1-devE.md §6): cờ cắt chuyển
-- dataobject -> record, meta instance cũ, bộ đếm id cũ, chỉ mục tra
-- ngược ánh xạ migration. Chỉ chạy ở profile postgres (Flyway);
-- profile H2 do Hibernate tạo bảng từ entity, không qua file này.
-- Không dual-write: (tenant, definition) ở đúng một trạng thái sở
-- hữu ghi tại một thời điểm (cổng E3); rollback trỏ lại bảng cũ.

create table do_cutover_flag (
    tenant_id      text not null,
    definition_key text not null,
    state          text not null check (state in
                       ('LEGACY','MIGRATING','RECORD','ROLLING_BACK')),
    checksum       text,
    migrated_count bigint not null default 0,
    cutover_at     timestamptz,
    updated_at     timestamptz not null,
    updated_by     text,
    primary key (tenant_id, definition_key)
);

create table do_legacy_instance_meta (
    tenant_id      text not null,
    definition_key text not null,
    old_id         text not null,
    version_offset bigint not null,
    created_at     timestamptz,
    created_by     text,
    primary key (tenant_id, definition_key, old_id)
);

create table do_legacy_id_counter (
    id         bigint primary key,
    next_value bigint not null
);
insert into do_legacy_id_counter (id, next_value)
select 1, coalesce(max(id), 0) + 1 from do_instance
on conflict (id) do nothing;

-- Ánh xạ V32 mới có PK (tenant, definition, old_id); adapter tra
-- ngược theo new_id và theo old_id trần (endpoint links).
create index ix_record_migration_map_new_id
    on record_migration_map (tenant_id, definition_key, new_id);
create index ix_record_migration_map_old_id
    on record_migration_map (tenant_id, old_id);
