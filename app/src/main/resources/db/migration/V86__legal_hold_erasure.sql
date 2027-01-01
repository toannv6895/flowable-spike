-- Robert L42 (T5 2027-01-01): legal hold + erasure request registry.
-- Retention already exists (audit_retention_config, housekeeping);
-- these tables add the fail-closed hold gate and the auditable
-- erasure lifecycle. Own-decision, reversible (drop tables to undo
-- before any hold is placed).
create table legal_hold (
    id varchar(64) primary key,
    tenant_id varchar(255) not null,
    resource_type varchar(255),
    resource_id varchar(255),
    reason varchar(2000) not null,
    placed_by varchar(255) not null,
    placed_at timestamp not null,
    released_by varchar(255),
    released_at timestamp
);
create index idx_legal_hold_tenant_active
    on legal_hold (tenant_id, released_at);

create table erasure_request (
    id varchar(64) primary key,
    tenant_id varchar(255) not null,
    subject_id varchar(255) not null,
    reason varchar(2000) not null,
    status varchar(32) not null,
    requested_by varchar(255) not null,
    requested_at timestamp not null,
    executed_by varchar(255),
    executed_at timestamp,
    anonymised_rows bigint
);
create index idx_erasure_request_tenant
    on erasure_request (tenant_id, requested_at);
