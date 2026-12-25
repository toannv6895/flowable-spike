-- Marketplace / application template package (2026-12-25):
-- so hang muc da cai de nang cap khong ghi de tuy bien + rollback
-- dinh nghia; mo rong layout_json cho shell menu/placeholder that
-- (2000 ky tu khong du cho application shell nhieu node).
create table record_template_item (
    id               uuid primary key,
    tenant_id        text not null,
    template_key     text not null,
    clone_suffix     text not null default '',
    kind             text not null,
    item_key         text not null,
    package_version  int  not null,
    content_hash     text not null,
    content_json     jsonb not null,
    previous_hash    text,
    previous_json    jsonb,
    previous_version int,
    created_at       timestamptz not null,
    updated_at       timestamptz not null,
    unique (tenant_id, template_key, clone_suffix, kind, item_key)
);

create index ix_record_template_item_tenant
    on record_template_item (tenant_id, template_key, clone_suffix);

alter table workspace_app_config
    alter column layout_json type varchar(100000);

alter table record_template_install
    drop constraint if exists record_template_install_status_check;
alter table record_template_install
    add constraint record_template_install_status_check
    check (status in ('IN_PROGRESS', 'INSTALLED',
                      'ALREADY_INSTALLED', 'PARTIAL', 'BLOCKED',
                      'ROLLED_BACK'));
