-- Inspect/Hub parity 2026-12-24, ih-hub slice [docs: Hub Tenant
-- Variables; own-decision: shape]. Tenant-scoped key/value config;
-- sensitive rows are write-only through the Hub API (GET returns
-- [redacted]). No runtime resolver reads this table yet
-- (carry-over, same stance as the tenant secret store).
-- Portable across PostgreSQL and the H2 dev profile; the dev
-- profile (Flyway off) creates the same DDL idempotently from
-- HubTenantVariableSchemaInitializer.
create table hub_tenant_variable (
    tenant_id varchar(255) not null,
    var_key varchar(100) not null,
    var_value text not null,
    sensitive boolean not null default false,
    updated_by varchar(255),
    updated_at timestamp(6) with time zone not null,
    primary key (tenant_id, var_key)
);
