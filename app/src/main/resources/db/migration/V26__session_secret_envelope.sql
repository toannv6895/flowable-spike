-- P0 secret at-rest (design §3.4, dev D): session token columns hold
-- enc:v2:<kid>:<b64(iv|ct)> envelopes (AAD tenant|subject|column),
-- which are longer than the plain tokens; widen to text.
-- csrf_token is encrypted too (original needed to render to the
-- frontend, so no hash-only store). Data migration is the optional
-- SessionEncryptionMigration runner; default cutover is re-login.
alter table bff_session alter column access_token type text;
alter table bff_session alter column refresh_token type text;
alter table bff_session alter column id_token type text;
alter table bff_session alter column csrf_token type text;
alter table oidc_pending_login alter column nonce type text;
alter table oidc_pending_login alter column code_verifier type text;
