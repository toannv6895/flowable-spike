-- Inspect breakpoints (docs/inspect-status.md). Definitions only;
-- the OSS engine has no breakpoint hook, effect is at async jobs /
-- wait states. timestamp(6) with time zone matches Instant entity.
create table inspect_breakpoint (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    scope_type varchar(32) not null,
    scope_id varchar(255) not null,
    activity_id varchar(255) not null,
    created_by varchar(255),
    created_at timestamp(6) with time zone not null,
    constraint uq_inspect_breakpoint
        unique (tenant_id, scope_type, scope_id, activity_id)
);
