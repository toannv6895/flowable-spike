-- Batch D (audit-event gap 2026-12-19): DMN decision audit,
-- housekeeping/retention config + run monitor, per-model history
-- level config. H2 + PostgreSQL compatible like V3-V17;
-- timestamp(6) with time zone matches Instant entities (Hibernate
-- validate on the postgres profile). Historic activity/plan-item
-- themselves stay in the Flowable engine history tables (no copy).
create table decision_audit (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    source varchar(32) not null,
    decision_service_key varchar(255),
    decision_key varchar(255) not null,
    decision_id varchar(255),
    scope_type varchar(32),
    scope_id varchar(255),
    process_instance_id varchar(255),
    case_instance_id varchar(255),
    task_id varchar(255),
    activity_id varchar(255),
    actor varchar(255),
    inputs_json text,
    outputs_json text,
    results_json text,
    failed boolean not null default false,
    error_message varchar(2000),
    duration_ms bigint,
    created_at timestamp(6) with time zone not null
);
create index idx_decision_audit_tenant_time
    on decision_audit (tenant_id, created_at);
create index idx_decision_audit_process
    on decision_audit (tenant_id, process_instance_id);
create index idx_decision_audit_case
    on decision_audit (tenant_id, case_instance_id);
create index idx_decision_audit_key
    on decision_audit (tenant_id, decision_key, created_at);

create table housekeeping_config (
    tenant_id varchar(255) not null primary key,
    retention_days integer not null default 365,
    schedule_enabled boolean not null default false,
    updated_by varchar(255),
    updated_at timestamp(6) with time zone not null
);

create table housekeeping_run (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    trigger_type varchar(32) not null,
    dry_run boolean not null default false,
    retention_days integer not null,
    cutoff timestamp(6) with time zone not null,
    status varchar(32) not null,
    started_by varchar(255),
    started_at timestamp(6) with time zone not null,
    finished_at timestamp(6) with time zone,
    process_instances bigint not null default 0,
    case_instances bigint not null default 0,
    audit_rows bigint not null default 0,
    document_rows bigint not null default 0,
    comment_rows bigint not null default 0,
    index_rows bigint not null default 0,
    decision_rows bigint not null default 0,
    truncated boolean not null default false,
    error_message varchar(2000)
);
create index idx_housekeeping_run_tenant_time
    on housekeeping_run (tenant_id, started_at);

create table history_level_config (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    model_type varchar(32) not null,
    model_key varchar(255) not null,
    history_level varchar(32) not null,
    updated_by varchar(255),
    updated_at timestamp(6) with time zone not null,
    constraint uq_history_level_config_model
        unique (tenant_id, model_type, model_key)
);
