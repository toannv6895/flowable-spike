-- Hub/Inspect-2 design §5.2 (dev Secret): tenant secret store,
-- write-only admin surface. ciphertext holds only the AES-256-GCM
-- envelope enc:v2:<kid>:<b64(iv|ct)> (AAD tenant|name, key from
-- spike.secrets.tenant.encryption-key-ref, never stored here);
-- plaintext values are never written to this table, and no API
-- returns the value. version increments on every rotate (PUT).
-- Portable across PostgreSQL and the H2 dev profile.
create table tenant_secret (
    tenant_id varchar(255) not null,
    name varchar(128) not null,
    ciphertext text not null,
    kid varchar(64) not null,
    version bigint not null,
    created_by varchar(255),
    updated_by varchar(255),
    created_at timestamp not null,
    updated_at timestamp not null,
    primary key (tenant_id, name)
);
