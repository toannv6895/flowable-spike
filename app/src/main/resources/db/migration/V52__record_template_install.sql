-- Core generic GĐ6 đội D: lịch sử + claim cài template
-- (gd6-design.md §3.5/§5.4). Một hàng cho mỗi
-- (tenant_id, template_key, template_version, clone_suffix):
-- cài lại idempotent cập nhật cùng hàng, claim IN_PROGRESS là
-- hàng rào đua cài song song. Gỡ template không xoá hàng này
-- cũng không xoá dữ liệu đã phát sinh.
create table record_template_install (
    id               uuid primary key,
    tenant_id        text not null,
    template_key     text not null,
    template_version int  not null,
    clone_suffix     text not null default '',
    status           text not null check (status in
                     ('IN_PROGRESS', 'INSTALLED',
                      'ALREADY_INSTALLED', 'PARTIAL', 'BLOCKED')),
    claim_token      text,
    installed_by     text not null,
    steps_json       jsonb not null default '[]'::jsonb,
    created_at       timestamptz not null,
    updated_at       timestamptz not null,
    unique (tenant_id, template_key, template_version, clone_suffix)
);

create index ix_record_template_install_tenant
    on record_template_install (tenant_id, updated_at desc);
