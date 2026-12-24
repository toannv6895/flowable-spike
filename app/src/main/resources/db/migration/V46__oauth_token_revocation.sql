-- Hub/OAuth revoke slice (2026-12-24): revoking minted tokens
-- when a registered OAuth2 client is disabled, its credential
-- is rotated, or it is deleted.
--
-- oauth_client gains the optional RFC 7009 revocation endpoint
-- and a per-incarnation registration_id (assigned by the
-- application on create/first edit; existing rows stay null
-- until then, which the runtime treats as the legacy
-- incarnation). Portable across PostgreSQL and H2.
alter table oauth_client add column revocation_url varchar(2048);
alter table oauth_client add column registration_id varchar(64);

-- Minted-token ledger + denylist. Tokens are keyed by SHA-256
-- hash; token_ciphertext is an AES-256-GCM envelope (tenant
-- secret crypto, AAD tenant|oauth-token:<key>:<hash>) kept
-- only so RFC 7009 revocation remains possible across
-- instances, and cleared once the provider confirms. It is
-- null when no encryption key is configured (hash-only
-- denylist, provider revocation reported unsupported).
-- client_secret_ref is a secret:// reference snapshot, never
-- a value. Rows survive client deletion so a recreated key
-- cannot resurrect a revoked hash; expired rows are purged
-- by the revocation sweeper.
create table oauth_minted_token (
    tenant_id varchar(255) not null,
    client_key varchar(64) not null,
    registration_id varchar(64),
    client_version bigint not null,
    token_kind varchar(16) not null,
    token_hash varchar(64) not null,
    token_ciphertext text,
    secret_fingerprint varchar(128),
    revocation_url varchar(2048),
    client_id varchar(512),
    client_secret_ref varchar(512),
    auth_method varchar(32),
    status varchar(16) not null,
    revocation_status varchar(16) not null,
    revoke_reason varchar(32),
    attempts int not null,
    last_attempt_at timestamp,
    expires_at timestamp not null,
    created_at timestamp not null,
    revoked_at timestamp,
    primary key (tenant_id, client_key, token_hash)
);

create index idx_oauth_minted_pending
    on oauth_minted_token (revocation_status, expires_at);
