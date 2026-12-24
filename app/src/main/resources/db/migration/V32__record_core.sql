-- Core generic GĐ1 (integrator S0 khung, gd1-design.md §3; thiết kế
-- gốc gọi V26; trên cây GĐ1 là V29, khi hợp nhất lên main
-- (main đã dùng tới V31) đánh số lại V32, ADR-0002).
-- Chỉ chạy ở profile postgres (spring.flyway.locations=db/migration,
-- Hibernate validate). recordstore dùng JDBC thuần, không JPA entity:
-- tránh Hibernate H2 tự tạo bảng JSONB giả và hai hành vi truy vấn.
-- Profile H2 nhận stub ném RECORD_STORE_REQUIRES_POSTGRES (lát D).
--
-- Khung S0 gồm: 5 bảng + bảng ánh xạ migration, hàm safe-cast
-- IMMUTABLE, chỉ mục nền. Chỉ mục biểu thức/trigram/promotion theo
-- trường do job registry tạo (CREATE INDEX CONCURRENTLY), không nằm
-- trong migration này.

-- Trigram cho trường searchable. Môi trường không có quyền tạo
-- extension thì không chặn migration: job chỉ mục báo failed rõ,
-- tìm chuỗi con vẫn đúng qua quét có trần + cảnh báo (gd1-design §4.4).
do $$
begin
    create extension if not exists pg_trgm;
exception when insufficient_privilege or feature_not_supported then
    raise notice 'pg_trgm unavailable: searchable index job will report failed';
end $$;

-- Safe-cast bắt buộc: mọi chỉ mục biểu thức số/ngày/bool đi qua đây,
-- cấm cast trực tiếp trong DDL sinh ra. Dữ liệu bẩn thành NULL trong
-- chỉ mục nhưng phải đếm được ở registry dirty_count + quarantine,
-- không biến mất im lặng khỏi aggregate/unique (cổng E1/E5).
create or replace function safe_numeric(text) returns numeric
    language plpgsql immutable as $$
begin
    return $1::numeric;
exception when others then
    return null;
end $$;

create or replace function safe_timestamptz(text) returns timestamptz
    language plpgsql immutable as $$
begin
    return $1::timestamptz;
exception when others then
    return null;
end $$;

create or replace function safe_date(text) returns date
    language plpgsql immutable as $$
begin
    return $1::date;
exception when others then
    return null;
end $$;

create or replace function safe_boolean(text) returns boolean
    language plpgsql immutable as $$
begin
    return $1::boolean;
exception when others then
    return null;
end $$;

-- Định nghĩa loại bản ghi theo version; publish đóng băng bất biến.
create table record_definition (
    id              uuid primary key,
    tenant_id       text not null,
    type_key        text not null,
    version         int  not null,
    status          text not null check (status in ('draft', 'published', 'retired')),
    definition_json jsonb not null,
    content_hash    text,
    allowed_groups  jsonb not null default '[]'::jsonb,
    created_at      timestamptz not null,
    created_by      text not null,
    published_at    timestamptz,
    published_by    text,
    unique (tenant_id, type_key, version)
);

-- Một draft duy nhất cho mỗi (tenant, loại).
create unique index uq_record_definition_one_draft
    on record_definition (tenant_id, type_key) where status = 'draft';

create index ix_record_definition_lookup
    on record_definition (tenant_id, type_key, status);

-- Bản ghi: bảng chung mọi loại/tenant, JSONB + slot promotion dùng
-- chung (registry cấp slot theo tenant+type+field; mọi truy vấn lọc
-- tenant_id + type_key trước). Decimal trong data lưu dạng chuỗi
-- JSON, không number, để chính xác tuyệt đối.
create table record_instance (
    id            uuid primary key,  -- UUIDv7 sinh ở app
    tenant_id     text not null,
    type_key      text not null,
    type_version  int  not null,
    parent_id     uuid,              -- dòng con là bản ghi riêng
    line_no       int,
    business_key  text,
    external_id   text,
    status        text not null,     -- cột hệ thống vòng đời
    data          jsonb not null,
    row_version   bigint not null default 1,
    source        text not null check (source in
                      ('ui', 'api', 'process', 'agent', 'import', 'migration')),
    created_at    timestamptz not null,
    created_by    text not null,
    updated_at    timestamptz not null,
    updated_by    text not null,
    deleted_at    timestamptz,
    deleted_by    text,
    -- Slot promotion: trần/loại text 4, num 4, ts 2, bool 2.
    prom_text_1   text,
    prom_text_2   text,
    prom_text_3   text,
    prom_text_4   text,
    prom_num_1    numeric,
    prom_num_2    numeric,
    prom_num_3    numeric,
    prom_num_4    numeric,
    prom_ts_1     timestamptz,
    prom_ts_2     timestamptz,
    prom_bool_1   boolean,
    prom_bool_2   boolean
);

-- Mọi truy vấn sinh vị từ deleted_at IS NULL khớp chỉ mục một phần
-- (bẫy Q2a GĐ0: thiếu vị từ p95 0,073 -> 28,0 ms; test EXPLAIN hồi
-- quy là cổng E6).
create index ix_record_instance_list
    on record_instance (tenant_id, type_key, status, created_at desc, id)
    where deleted_at is null;

create index ix_record_instance_children
    on record_instance (tenant_id, type_key, parent_id, line_no)
    where parent_id is not null and deleted_at is null;

create unique index uq_record_instance_business_key
    on record_instance (tenant_id, type_key, business_key)
    where deleted_at is null and business_key is not null;

create unique index uq_record_instance_external_id
    on record_instance (tenant_id, type_key, external_id)
    where deleted_at is null and external_id is not null;

create index ix_record_instance_data_gin
    on record_instance using gin (data jsonb_path_ops);

-- Chỉ mục slot promotion; unique promoted do job registry tạo khi có
-- trường unique cấp slot đó.
create index ix_record_instance_prom_text_1
    on record_instance (tenant_id, type_key, prom_text_1) where deleted_at is null;
create index ix_record_instance_prom_text_2
    on record_instance (tenant_id, type_key, prom_text_2) where deleted_at is null;
create index ix_record_instance_prom_text_3
    on record_instance (tenant_id, type_key, prom_text_3) where deleted_at is null;
create index ix_record_instance_prom_text_4
    on record_instance (tenant_id, type_key, prom_text_4) where deleted_at is null;
create index ix_record_instance_prom_num_1
    on record_instance (tenant_id, type_key, prom_num_1) where deleted_at is null;
create index ix_record_instance_prom_num_2
    on record_instance (tenant_id, type_key, prom_num_2) where deleted_at is null;
create index ix_record_instance_prom_num_3
    on record_instance (tenant_id, type_key, prom_num_3) where deleted_at is null;
create index ix_record_instance_prom_num_4
    on record_instance (tenant_id, type_key, prom_num_4) where deleted_at is null;
create index ix_record_instance_prom_ts_1
    on record_instance (tenant_id, type_key, prom_ts_1) where deleted_at is null;
create index ix_record_instance_prom_ts_2
    on record_instance (tenant_id, type_key, prom_ts_2) where deleted_at is null;
create index ix_record_instance_prom_bool_1
    on record_instance (tenant_id, type_key, prom_bool_1) where deleted_at is null;
create index ix_record_instance_prom_bool_2
    on record_instance (tenant_id, type_key, prom_bool_2) where deleted_at is null;

-- Quan hệ n-n và quan hệ cần truy vấn ngược. Reference đơn trị nằm
-- trong data + kiểm tồn tại/cùng tenant/chưa xoá mềm trong cùng giao
-- dịch ghi (không FK: đích cùng bảng chung khác loại, FK không diễn
-- đạt được "đúng loại đích").
create table record_relation (
    from_id      uuid not null,
    tenant_id    text not null,
    relation_key text not null,
    to_id        uuid not null,
    created_at   timestamptz not null,
    created_by   text not null,
    primary key (from_id, relation_key, to_id)
);

create index ix_record_relation_reverse
    on record_relation (tenant_id, to_id, relation_key);

-- Audit GĐ1 + mầm outbox/projection: ghi cùng giao dịch với thay đổi
-- bản ghi, payload chỉ trường projectable trước/sau. Không
-- UPDATE/DELETE ở tầng ứng dụng.
create table record_change_log (
    seq            bigserial primary key,
    tenant_id      text not null,
    record_id      uuid not null,
    type_key       text not null,
    type_version   int  not null,
    op             text not null check (op in
                       ('created', 'updated', 'deleted', 'restored')),
    changed_fields jsonb not null default '[]'::jsonb,
    payload        jsonb not null default '{}'::jsonb,
    actor_id       text not null,
    source         text not null,
    at             timestamptz not null
);

create index ix_record_change_log_tenant_seq
    on record_change_log (tenant_id, seq);

create index ix_record_change_log_record
    on record_change_log (tenant_id, record_id, seq);

-- Registry chỉ mục + promotion: job nền một worker, khoá advisory
-- lock theo tenant+type, xử lý pending -> building -> ready/failed.
-- Publish không chờ index xong; truy vấn trường chưa ready vẫn đúng
-- kết quả, API định nghĩa lộ trạng thái cho người thiết kế.
create table record_field_index (
    tenant_id   text not null,
    type_key    text not null,
    field_key   text not null,
    kind        text not null check (kind in ('expression', 'trigram', 'promoted')),
    slot        text,
    index_name  text,
    status      text not null check (status in
                    ('pending', 'building', 'ready', 'failed', 'dropped')),
    dirty_count bigint not null default 0,
    last_error  text,
    created_at  timestamptz not null,
    ready_at    timestamptz,
    primary key (tenant_id, type_key, field_key, kind)
);

-- Ánh xạ id cũ -> mới khi chuyển dữ liệu dataobject (lát E); giữ tra
-- cứu ngược, không ghi đè định nghĩa cũ.
create table record_migration_map (
    tenant_id      text not null,
    definition_key text not null,
    old_id         text not null,
    new_id         uuid not null,
    migrated_at    timestamptz not null,
    primary key (tenant_id, definition_key, old_id)
);
