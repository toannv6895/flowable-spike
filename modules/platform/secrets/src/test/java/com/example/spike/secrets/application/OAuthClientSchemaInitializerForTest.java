package com.example.spike.secrets.application;

/** Shared minted-token ledger DDL for slice tests (V46). */
final class OAuthClientSchemaInitializerForTest {

    static final String MINTED_DDL =
            "create table oauth_minted_token ("
                    + "tenant_id varchar(255) not null, "
                    + "client_key varchar(64) not null, "
                    + "registration_id varchar(64), "
                    + "client_version bigint not null, "
                    + "token_kind varchar(16) not null, "
                    + "token_hash varchar(64) not null, "
                    + "token_ciphertext text, "
                    + "secret_fingerprint varchar(128), "
                    + "revocation_url varchar(2048), "
                    + "client_id varchar(512), "
                    + "client_secret_ref varchar(512), "
                    + "auth_method varchar(32), "
                    + "status varchar(16) not null, "
                    + "revocation_status varchar(16) not null, "
                    + "revoke_reason varchar(32), "
                    + "attempts int not null, "
                    + "last_attempt_at timestamp, "
                    + "expires_at timestamp not null, "
                    + "created_at timestamp not null, "
                    + "revoked_at timestamp, "
                    + "primary key (tenant_id, client_key, "
                    + "token_hash))";

    private OAuthClientSchemaInitializerForTest() {
    }
}
