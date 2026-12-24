-- Deployment environment registry (subdomain + SSO per
-- environment, 2026-12-24, own-decision: Hub/Inspect demo
-- 404/403, no observed parity). One row per (tenant, env_key):
-- dev/test/prod or custom key, host_prefix.base_domain routes to
-- it, own OIDC issuer/client/redirect/scopes/audience, role
-- mapping and per-environment access/admin groups. The client
-- secret is write-only into the tenant secret store; only a
-- secret:// reference is kept here. Host (host_prefix,
-- base_domain) is unique across tenants so a subdomain resolves
-- to exactly one tenant+environment. Portable PostgreSQL + H2
-- dev (dev uses Hibernate DDL). Renumber at integrator merge if
-- V50 is claimed by a parallel branch.
create table deployment_environment (
    tenant_id varchar(255) not null,
    env_key varchar(64) not null,
    display_name varchar(255),
    host_prefix varchar(63) not null,
    base_domain varchar(255) not null,
    production boolean not null,
    enabled boolean not null,
    oidc_issuer varchar(2048),
    oidc_client_id varchar(255),
    oidc_client_secret_ref varchar(512),
    oidc_redirect_uri varchar(2048),
    oidc_scopes varchar(1024),
    oidc_audience varchar(255),
    role_mapping_json varchar(100000),
    access_groups varchar(4096),
    admin_groups varchar(4096),
    version bigint not null,
    updated_by varchar(255),
    updated_at timestamp(6) with time zone not null,
    last_test_json varchar(100000),
    primary key (tenant_id, env_key),
    unique (host_prefix, base_domain)
);
