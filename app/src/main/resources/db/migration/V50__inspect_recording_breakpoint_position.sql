-- Inspect parity 2026-12-24 (architect contract ih-inspect):
-- recording (Current Test) storage + breakpoint before/after.
-- Breakpoints keep the OSS limit: async jobs / wait states only,
-- synchronous execution cannot be stopped (docs/inspect-status.md).
alter table inspect_breakpoint
    add column position varchar(16) not null default 'before';
alter table inspect_breakpoint
    drop constraint uq_inspect_breakpoint;
alter table inspect_breakpoint
    add constraint uq_inspect_breakpoint
    unique (tenant_id, scope_type, scope_id, activity_id, position);

create table inspect_recording (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    type varchar(32) not null,
    instance_id varchar(255) not null,
    definition_key varchar(255) not null,
    name varchar(255),
    status varchar(32) not null,
    steps jsonb not null default '[]'::jsonb,
    created_by varchar(255),
    created_at timestamp(6) with time zone not null,
    finished_at timestamp(6) with time zone,
    test_model_key varchar(255)
);
create index idx_inspect_recording_tenant
    on inspect_recording (tenant_id, created_at desc);
create index idx_inspect_recording_instance
    on inspect_recording (tenant_id, type, instance_id, status);
