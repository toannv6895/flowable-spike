-- Content store foundation (Documents batch): one content_item table for
-- files (each version a row, chain via version_parent_id) and folders
-- (mime_type inode/directory, tree via parent_folder_id), plus
-- content_definition for document/content types (3 defaults seeded per
-- tenant at runtime; Design editor is DOC-04). Bytes stay in the shared
-- form-file storage (filesystem/S3), keyed by storage_name.
-- Column types match the JPA entities so the postgres profile validates.

create table content_item (
    id varchar(255) not null,
    tenant_id varchar(255) not null,
    name varchar(255) not null,
    mime_type varchar(255),
    size bigint not null,
    parent_folder_id varchar(255),
    folder boolean not null,
    special boolean not null,
    scope_type varchar(255),
    scope_id varchar(255),
    task_id varchar(255),
    process_instance_id varchar(255),
    definition_id varchar(255),
    metadata_json text,
    version integer not null,
    version_parent_id varchar(255),
    storage_name varchar(255),
    origin varchar(255),
    legacy_id varchar(255),
    url varchar(2000),
    description varchar(2000),
    created_by varchar(255),
    created_at timestamp(6) with time zone not null,
    last_modified_by varchar(255),
    last_modified_at timestamp(6) with time zone not null,
    primary key (id)
);
create index idx_content_item_tenant_parent
    on content_item (tenant_id, parent_folder_id);
create index idx_content_item_tenant_version_parent
    on content_item (tenant_id, version_parent_id);
create index idx_content_item_tenant_scope
    on content_item (tenant_id, scope_type, scope_id);
create index idx_content_item_tenant_task
    on content_item (tenant_id, task_id);
create index idx_content_item_tenant_legacy
    on content_item (tenant_id, legacy_id);
create index idx_content_item_tenant_origin
    on content_item (tenant_id, origin);

create table content_definition (
    id varchar(255) not null,
    tenant_id varchar(255) not null,
    definition_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    metadata_form_key varchar(255),
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    primary key (id),
    constraint uk_content_definition_tenant_key_version
        unique (tenant_id, definition_key, version)
);
create index idx_content_definition_tenant on content_definition (tenant_id);
