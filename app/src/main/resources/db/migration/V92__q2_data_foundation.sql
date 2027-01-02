-- Q2 data foundation 2027-01-02: grid presence shared store,
-- async export jobs, do_instance pushdown indexes.
-- @Version on do_instance.version needs no schema change (column
-- already exists); Hibernate checks it in UPDATE/DELETE WHERE.
create table if not exists grid_presence (
    tenant_id varchar(255) not null,
    definition_key varchar(255) not null,
    row_id varchar(255) not null,
    user_id varchar(255) not null,
    mode varchar(32) not null,
    expires_at timestamp not null,
    primary key (tenant_id, definition_key, row_id, user_id)
);
create index if not exists idx_grid_presence_lookup
    on grid_presence (tenant_id, definition_key, expires_at);

create table if not exists grid_export_job (
    job_id varchar(64) primary key,
    tenant_id varchar(255) not null,
    user_id varchar(255) not null,
    definition_key varchar(255),
    status varchar(32) not null,
    row_count bigint,
    error_code varchar(128),
    error_message varchar(1024),
    filename varchar(255),
    content_type varchar(255),
    content bytea,
    created_at timestamp not null,
    expires_at timestamp not null
);
create index if not exists idx_grid_export_job_tenant
    on grid_export_job (tenant_id, user_id, created_at);

create index if not exists idx_do_instance_tenant_def_id
    on do_instance (tenant_id, definition_key, id);
create index if not exists idx_do_instance_tenant_def_ext
    on do_instance (tenant_id, definition_key, external_id);
