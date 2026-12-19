-- Model types đợt 2: dashboardComponent / notification / decisionService.
-- Versioned definition tables (document/template pattern: content_json
-- keeps the observed Enterprise model shape verbatim, unknown fields
-- round-trip, soft delete so a removed seed is not re-seeded).
-- notification_email_queue gains the notification model key/version +
-- task id so a queued mail traces back to the model that produced it.
-- Compatible with H2 + PostgreSQL like V3-V9; not yet validated on a
-- real PostgreSQL (same debt as V3-V9).
create table dashboard_component_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    component_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_dashboard_component_version
        unique (tenant_id, component_key, version)
);

create table notification_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    notification_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_notification_definition_version
        unique (tenant_id, notification_key, version)
);

create table decision_service_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    decision_service_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_decision_service_version
        unique (tenant_id, decision_service_key, version)
);

alter table notification_email_queue
    add column notification_key varchar(255);
alter table notification_email_queue
    add column notification_version integer;
alter table notification_email_queue add column task_id varchar(255);
