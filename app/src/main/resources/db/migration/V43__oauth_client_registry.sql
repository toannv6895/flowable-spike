-- Design 2026-12-24 section 3.1 (OAuth slice): tenant-scoped
-- OAuth2 client registry. client_secret_ref holds only a
-- secret://tenant/<name> or secret://<name> reference; a plain
-- client secret is never accepted or stored in this table, and
-- no API returns a secret value. version increments on every
-- update (optimistic lock + token-cache invalidation key);
-- status DISABLED blocks runtime resolution before any cached
-- token can be served, and deletion requires DISABLED first.
-- Portable across PostgreSQL and the H2 dev profile.
create table oauth_client (
    tenant_id varchar(255) not null,
    client_key varchar(64) not null,
    display_name varchar(255),
    token_url varchar(2048) not null,
    token_exchange_url varchar(2048),
    client_id varchar(512) not null,
    client_secret_ref varchar(512) not null,
    auth_method varchar(32) not null,
    scope varchar(1024),
    audience varchar(512),
    allowed_propagation_modes varchar(128) not null,
    status varchar(16) not null,
    version bigint not null,
    created_by varchar(255),
    updated_by varchar(255),
    created_at timestamp not null,
    updated_at timestamp not null,
    primary key (tenant_id, client_key)
);
