-- Core generic GĐ2-A: định nghĩa hành động publish từ DB
-- (gd2-design.md §3 cụm A + §5). Vòng đời draft -> validate ->
-- publish đóng băng bất biến + content_hash, bản published cũ
-- chuyển retired. Execute không ghim version đọc bản published
-- hiện hành; ghim version đọc đúng bản đã publish đó (kể cả đã bị
-- thay thế) chừng nào hành động còn bản published hiện hành;
-- retire gỡ bản hiện hành = công tắc tắt mọi lần thi hành mới.
-- Một draft duy
-- nhất cho mỗi (tenant, action_key) như record_definition V32.
create table data_action_definition (
    id              uuid primary key,
    tenant_id       text not null,
    action_key      text not null,
    version         int  not null,
    status          text not null check (status in
                      ('draft', 'published', 'retired')),
    definition_json jsonb not null,
    content_hash    text,
    caller_groups   jsonb not null default '[]'::jsonb,
    created_at      timestamptz not null,
    created_by      text not null,
    published_at    timestamptz,
    published_by    text,
    unique (tenant_id, action_key, version)
);

create unique index uq_data_action_definition_one_draft
    on data_action_definition (tenant_id, action_key)
    where status = 'draft';

create index ix_data_action_definition_lookup
    on data_action_definition (tenant_id, action_key, status);
