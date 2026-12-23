-- DOC-08 rendition cache + DOC-10 search indexes.
-- One generated rendition (thumbnail PNG / PDF) per content item + kind;
-- every version is its own content_item row, so a new version generates
-- its rendition lazily instead of reusing the previous version's.
-- Bytes live in the shared form-file storage (filesystem/S3), keyed by
-- storage_name. Column types match the JPA entity so the postgres
-- profile validates; plain SQL, H2 + Postgres compatible.

create table content_rendition (
    id varchar(255) not null,
    tenant_id varchar(255) not null,
    content_item_id varchar(255) not null,
    kind varchar(32) not null,
    storage_name varchar(255) not null,
    mime_type varchar(255) not null,
    size bigint not null,
    created_at timestamp(6) with time zone not null,
    primary key (id),
    constraint uk_content_rendition_item_kind
        unique (tenant_id, content_item_id, kind)
);
create index idx_content_rendition_tenant_item
    on content_rendition (tenant_id, content_item_id);

-- DOC-10 query/content-items filters. Scope (tenant, scope_type,
-- scope_id) and version-parent indexes already exist from V3.
create index idx_content_item_tenant_name
    on content_item (tenant_id, name);
create index idx_content_item_tenant_definition
    on content_item (tenant_id, definition_id);
create index idx_content_item_tenant_created
    on content_item (tenant_id, created_at);
create index idx_content_item_tenant_modified
    on content_item (tenant_id, last_modified_at);
