# Config, env inventory, bootstrap secrets, rotation

Generated inventory from application*.properties (regenerate when
properties change; 170 env vars). Required-vs-optional is
derived from the placeholder default: no default = must be set when
the owning feature/profile is used. This is the L61 inventory floor;
typed @Validated config for every key remains open work.

<!-- ENV-INVENTORY:BEGIN -->
| Env var | Property | Requirement |
|---|---|---
| AUDIT_CHAIN_ENABLED | spike.audit.chain.enabled | default: true |
| AUDIT_DIFF_HMAC_KEY | spike.audit.chain.diff-hmac-key | default: empty |
| AUDIT_RETENTION_CRON | spike.audit.retention.cron | default: 0 30 3 * * * |
| AUDIT_RETENTION_DEFAULT_DAYS | spike.audit.retention.default-days | default: 365 |
| AUDIT_RETENTION_SCHEDULE_ENABLED | spike.audit.retention.schedule-enabled | default: false |
| AWS_ACCESS_KEY_REF | spike.secrets.aws.access-key-ref | default: empty |
| AWS_REGION | spike.secrets.aws.region | default: empty |
| AWS_SECRETS_ENABLED | spike.secrets.aws.enabled | default: false |
| AWS_SECRETS_ENDPOINT | spike.secrets.aws.endpoint | default: empty |
| AWS_SECRET_KEY_REF | spike.secrets.aws.secret-key-ref | default: empty |
| AWS_SESSION_TOKEN_REF | spike.secrets.aws.session-token-ref | default: empty |
| AZURE_ACCESS_TOKEN_REF | spike.secrets.azure.access-token-ref | default: empty |
| AZURE_CLIENT_ID | spike.secrets.azure.client-id | default: empty |
| AZURE_CLIENT_SECRET_REF | spike.secrets.azure.client-secret-ref | default: empty |
| AZURE_KEYVAULT_ENABLED | spike.secrets.azure.enabled | default: false |
| AZURE_KEYVAULT_URL | spike.secrets.azure.vault-url | default: empty |
| AZURE_TENANT_ID | spike.secrets.azure.tenant-id | default: empty |
| COGNITO_ACCESS_KEY_REF | spike.identity.directory.cognito.access-key-ref | default: empty |
| COGNITO_ENDPOINT | spike.identity.directory.cognito.endpoint | default: empty |
| COGNITO_REGION | spike.identity.directory.cognito.region | default: empty |
| COGNITO_SECRET_KEY_REF | spike.identity.directory.cognito.secret-key-ref | default: empty |
| COGNITO_USER_POOL_ID | spike.identity.directory.cognito.user-pool-id | default: empty |
| DB_IDLE_IN_TX_TIMEOUT_MS | spring.datasource.hikari.connection-init-sql | default: 60000 |
| DB_LOCK_TIMEOUT_MS | spring.datasource.hikari.connection-init-sql | default: 5000 |
| DB_POOL_CONNECTION_TIMEOUT_MS | spring.datasource.hikari.connection-timeout | default: 10000 |
| DB_POOL_IDLE_TIMEOUT_MS | spring.datasource.hikari.idle-timeout | default: 600000 |
| DB_POOL_KEEPALIVE_MS | spring.datasource.hikari.keepalive-time | default: 300000 |
| DB_POOL_LEAK_DETECTION_MS | spring.datasource.hikari.leak-detection-threshold | default: 60000 |
| DB_POOL_MAX | spring.datasource.hikari.maximum-pool-size | default: 30 |
| DB_POOL_MAX_LIFETIME_MS | spring.datasource.hikari.max-lifetime | default: 1800000 |
| DB_POOL_MIN_IDLE | spring.datasource.hikari.minimum-idle | default: 10 |
| DB_POOL_NAME | spring.datasource.hikari.pool-name | default: flowable-pool |
| DB_POOL_VALIDATION_TIMEOUT_MS | spring.datasource.hikari.validation-timeout | default: 3000 |
| DB_STATEMENT_TIMEOUT_MS | spring.datasource.hikari.connection-init-sql | default: 30000 |
| EMAIL_RECOVERY_BATCH_SIZE | spike.notification.recovery.batch-size | default: 50 |
| EMAIL_RECOVERY_MAX_ATTEMPTS | spike.notification.recovery.max-attempts | default: 5 |
| EMAIL_RECOVERY_POLL_MS | spike.notification.recovery.poll-ms | default: 30000 |
| FORM_FILES_DIR | spike.form.files.directory | default: ./data/form-files |
| FORM_FILES_S3_BUCKET | spike.form.files.s3.bucket | default: empty |
| FORM_FILES_S3_ENDPOINT | spike.form.files.s3.endpoint | default: empty |
| FORM_FILES_S3_PREFIX | spike.form.files.s3.prefix | default: form-files |
| FORM_FILES_S3_REGION | spike.form.files.s3.region | default: ${AWS_REGION: |
| FORM_FILES_STORAGE | spike.form.files.storage | default: filesystem |
| GOVERNANCE_LEGACY_APP_OWNER | spike.governance.legacy-app-owner | default: group:admin |
| GOVERNANCE_LEGACY_BACKFILL_ENABLED | spike.governance.legacy-backfill.enabled | default: true |
| HOUSEKEEPING_CRON | spike.housekeeping.cron | default: 0 0 3 * * * |
| HOUSEKEEPING_RETENTION_DAYS | spike.housekeeping.retention-days | default: 365 |
| HOUSEKEEPING_SCHEDULE_ENABLED | spike.housekeeping.schedule-enabled | default: false |
| IDENTITY_DIRECTORY_CACHE_TTL | spike.identity.directory.cache-ttl-seconds | default: 300 |
| IDENTITY_DIRECTORY_SYNC_ANOMALY_DROP_PERCENT | spike.identity.directory.sync.anomaly-drop-percent | default: 50 |
| IDENTITY_DIRECTORY_SYNC_ENABLED | spike.identity.directory.sync.enabled | default: false |
| IDENTITY_DIRECTORY_SYNC_EVENT_TOKEN_REF | spike.identity.directory.sync.event-token-ref | default: empty |
| IDENTITY_DIRECTORY_SYNC_INTERVAL_MS | spike.identity.directory.sync.interval-ms | default: 900000 |
| IDENTITY_DIRECTORY_SYNC_MAX_ATTEMPTS | spike.identity.directory.sync.max-attempts | default: 3 |
| IDENTITY_DIRECTORY_SYNC_RECONCILE_CRON | spike.identity.directory.sync.reconcile-cron | default: 0 30 2 * * * |
| IDENTITY_DIRECTORY_SYNC_RETRY_BACKOFF_MS | spike.identity.directory.sync.retry-backoff-ms | default: 5000 |
| IDENTITY_DIRECTORY_TENANT | spike.identity.directory.tenant-id | default: default |
| IDENTITY_DIRECTORY_TYPE | spike.identity.directory.type | default: local |
| IDENTITY_SAML_ACS_URL | spike.identity.saml.acs-url | default: empty |
| IDENTITY_SAML_DEFAULT_TENANT | spike.identity.saml.default-tenant | default: empty |
| IDENTITY_SAML_ENABLED | spike.identity.saml.enabled | default: false |
| IDENTITY_SAML_IDP_CERTIFICATE | spike.identity.saml.idp-certificate | default: empty |
| IDENTITY_SAML_IDP_ENTITY_ID | spike.identity.saml.idp-entity-id | default: empty |
| IDENTITY_SAML_IDP_SLO_URL | spike.identity.saml.idp-slo-url | default: empty |
| IDENTITY_SAML_IDP_SSO_URL | spike.identity.saml.idp-sso-url | default: empty |
| IDENTITY_SAML_JIT_ENABLED | spike.identity.saml.jit-enabled | default: true |
| IDENTITY_SAML_PRESET | spike.identity.saml.preset | default: generic |
| IDENTITY_SAML_REQUIRE_ENCRYPTED | spike.identity.saml.require-encrypted-assertion | default: false |
| IDENTITY_SAML_SP_CERTIFICATE | spike.identity.saml.sp-certificate | default: empty |
| IDENTITY_SAML_SP_ENTITY_ID | spike.identity.saml.sp-entity-id | default: empty |
| IDENTITY_SAML_SP_PRIVATE_KEY | spike.identity.saml.sp-private-key | default: empty |
| IDENTITY_SCIM_ENABLED | spike.identity.directory.scim.enabled | default: false |
| IDENTITY_SCIM_TENANT | spike.identity.directory.scim.tenant-id | default: empty |
| IDENTITY_SCIM_TOKEN_REF | spike.identity.directory.scim.provisioner-token-ref | default: empty |
| IDENTITY_SESSION_CLEANUP_MS | spike.identity.session.cleanup-ms | default: 300000 |
| IDENTITY_SESSION_ENCRYPTION_KEY_REF | spike.identity.session.encryption-key-ref | default: empty |
| IDENTITY_SESSION_STORE | spike.identity.session.store | default: jdbc |
| INSPECT_WRITE_ENABLED | spike.inspect.write-enabled | default: false |
| JPA_QUERY_TIMEOUT_MS | spring.jpa.properties.jakarta.persistence.query.timeout | default: 30000 |
| KEYCLOAK_BASE_URL | spike.identity.directory.keycloak.base-url | default: empty |
| KEYCLOAK_CLIENT_ID | spike.identity.directory.keycloak.client-id | default: empty |
| KEYCLOAK_CLIENT_SECRET_REF | spike.identity.directory.keycloak.client-secret-ref | default: empty |
| KEYCLOAK_PASSWORD_REF | spike.identity.directory.keycloak.password-ref | default: empty |
| KEYCLOAK_REALM | spike.identity.directory.keycloak.realm | default: master |
| KEYCLOAK_USERNAME | spike.identity.directory.keycloak.username | default: empty |
| LOAD_SHED_ENABLED | spike.reliability.load-shed-enabled | default: true |
| MAX_CONCURRENT_REQUESTS | spike.reliability.max-concurrent-requests | default: 160 |
| NOTIFICATION_APPROVAL_BASE_URL | spike.notification.approval-base-url | default: empty |
| NOTIFICATION_MAIL_ENABLED | spike.notification.mail.enabled | default: false |
| NOTIFICATION_MAIL_FROM | spike.notification.mail.from | default: empty |
| NOTIFICATION_MAIL_HOST | spike.notification.mail.host | default: empty |
| NOTIFICATION_MAIL_LOCAL_HOST | spike.notification.mail.local-host | default: empty |
| NOTIFICATION_MAIL_PASSWORD_SECRET | spike.notification.mail.password-secret | default: empty |
| NOTIFICATION_MAIL_PORT | spike.notification.mail.port | default: 587 |
| NOTIFICATION_MAIL_SSL | spike.notification.mail.ssl | default: false |
| NOTIFICATION_MAIL_STARTTLS | spike.notification.mail.starttls | default: true |
| NOTIFICATION_MAIL_USERNAME_SECRET | spike.notification.mail.username-secret | default: empty |
| OIDC_AUDIENCE | spike.identity.oidc.audience | default: empty |
| OIDC_AUTHORIZATION_URI | spike.identity.oidc.authorization-uri | default: empty |
| OIDC_CLIENT_ID | spike.identity.oidc.client-id | default: empty |
| OIDC_CLIENT_SECRET_REF | spike.identity.oidc.client-secret-ref | default: empty |
| OIDC_DEFAULT_TENANT | spike.identity.oidc.default-tenant | default: empty |
| OIDC_DISCOVERY_URI | spike.identity.oidc.discovery-uri | default: empty |
| OIDC_END_SESSION_URI | spike.identity.oidc.end-session-uri | default: empty |
| OIDC_GROUPS_CLAIM | spike.identity.oidc.groups-claim | default: empty |
| OIDC_INTROSPECTION_URI | spike.identity.oidc.introspection-uri | default: empty |
| OIDC_ISSUER_URI | spike.identity.oidc.issuer-uri | default: empty |
| OIDC_JWK_SET_URI | spike.identity.oidc.jwk-set-uri | default: empty |
| OIDC_OPAQUE_INTROSPECTION | spike.identity.oidc.opaque-token-introspection | default: false |
| OIDC_POST_LOGOUT_REDIRECT_URI | spike.identity.oidc.post-logout-redirect-uri | default: empty |
| OIDC_PRESET | spike.identity.oidc.preset | default: generic |
| OIDC_REDIRECT_URI | spike.identity.oidc.redirect-uri | default: empty |
| OIDC_ROLES_CLAIM | spike.identity.oidc.roles-claim | default: empty |
| OIDC_SCOPES | spike.identity.oidc.scopes | default: empty |
| OIDC_SESSION_COOKIE_SECURE | spike.identity.oidc.session-cookie-secure | default: true |
| OIDC_SESSION_TTL_SECONDS | spike.identity.oidc.session-ttl-seconds | default: 28800 |
| OIDC_TENANT_CLAIM | spike.identity.oidc.tenant-claim | default: empty |
| OIDC_TOKEN_URI | spike.identity.oidc.token-uri | default: empty |
| OIDC_USER_CLAIM | spike.identity.oidc.user-claim | default: empty |
| OIDC_USER_INFO_URI | spike.identity.oidc.user-info-uri | default: empty |
| OKTA_API_TOKEN_REF | spike.identity.directory.okta.api-token-ref | default: empty |
| OKTA_BASE_URL | spike.identity.directory.okta.base-url | default: empty |
| OTLP_METRICS_ENDPOINT | management.otlp.metrics.export.url | default: http://localhost:4318/v1/metrics |
| OTLP_METRICS_EXPORT_ENABLED | management.otlp.metrics.export.enabled | default: false |
| OTLP_TRACES_ENDPOINT | management.opentelemetry.tracing.export.otlp.endpoint | default: http://localhost:4318/v1/traces |
| OTLP_TRACING_EXPORT_ENABLED | management.tracing.export.otlp.enabled | default: false |
| PROMETHEUS_SCRAPE_TOKEN | spike.observability.prometheus.scrape-token | default: empty |
| QUICKWIT_APP_LOGS_ENABLED | spike.audit.quickwit.app-logs-enabled | default: true |
| QUICKWIT_APP_LOG_BUFFER_SIZE | spike.audit.quickwit.app-log-buffer-size | default: 1000 |
| QUICKWIT_APP_LOG_FLUSH_MS | spike.audit.quickwit.app-log-flush-ms | default: 2000 |
| QUICKWIT_APP_LOG_INDEX | spike.audit.quickwit.app-log-index | default: app-logs-v1 |
| QUICKWIT_APP_LOG_MIN_LEVEL | spike.audit.quickwit.app-log-min-level | default: INFO |
| QUICKWIT_APP_LOG_RETENTION_DAYS | spike.audit.quickwit.app-log-retention-days | default: 90 |
| QUICKWIT_BASE_URL | spike.audit.quickwit.base-url | default: http://localhost:7280 |
| QUICKWIT_BATCH_SIZE | spike.audit.quickwit.batch-size | default: 200 |
| QUICKWIT_CAPTURE_ENABLED | spike.audit.quickwit.capture-enabled | default: true |
| QUICKWIT_ENABLED | spike.audit.quickwit.enabled | default: false |
| QUICKWIT_INDEX | spike.audit.quickwit.index | default: audit-events-v2 |
| QUICKWIT_INGEST_TIMEOUT_MS | spike.audit.quickwit.ingest-timeout-ms | default: 10000 |
| QUICKWIT_MAX_ATTEMPTS | spike.audit.quickwit.max-attempts | default: 10 |
| QUICKWIT_METASTORE_BOOTSTRAP_ENABLED | spike.audit.quickwit.metastore-bootstrap.enabled | default: false |
| QUICKWIT_METASTORE_DB | spike.audit.quickwit.metastore-bootstrap.database | default: quickwit_metastore |
| QUICKWIT_METASTORE_USER | spike.audit.quickwit.metastore-bootstrap.username | default: quickwit |
| QUICKWIT_RELAY_ENABLED | spike.audit.quickwit.relay-enabled | default: true |
| QUICKWIT_RELAY_POLL_MS | spike.audit.quickwit.relay-poll-ms | default: 2000 |
| QUICKWIT_RETENTION_DAYS | spike.audit.quickwit.retention-days | default: 365 |
| QUICKWIT_SEARCH_TIMEOUT_MS | spike.audit.quickwit.search-timeout-ms | default: 2000 |
| QUICKWIT_SENT_RETENTION_DAYS | spike.audit.quickwit.sent-retention-days | default: 7 |
| RBAC_ENFORCE_DESIGN | spike.rbac.enforce.design | default: true |
| RBAC_ENFORCE_HUB | spike.rbac.enforce.hub | default: true |
| RBAC_ENFORCE_INSPECT | spike.rbac.enforce.inspect | default: true |
| RBAC_ENFORCE_WORK | spike.rbac.enforce.work | default: true |
| RBAC_SHADOW_ENABLED | spike.rbac.shadow-enabled | default: true |
| RECORD_PROJECTION_BACKEND | spike.record.projection.backend | default: local |
| RECORD_PROJECTION_BATCH_SIZE | spike.record.projection.batch-size | default: 200 |
| RECORD_PROJECTION_ENABLED | spike.record.projection.enabled | default: true |
| RECORD_PROJECTION_EXTERNAL_BASE_URL | spike.record.projection.external-base-url | default: http://localhost:7280 |
| RECORD_PROJECTION_EXTERNAL_ENABLED | spike.record.projection.external-enabled | default: false |
| RECORD_PROJECTION_EXTERNAL_INDEX | spike.record.projection.external-index | default: record-projection-v1 |
| RECORD_PROJECTION_POLL_MS | spike.record.projection.poll-ms | default: 2000 |
| SCHEDULING_POOL_SIZE | spring.task.scheduling.pool.size | default: 8 |
| SECRETS_CACHE_TTL_SECONDS | spike.secrets.cache-ttl-seconds | default: 300 |
| SHUTDOWN_PHASE_TIMEOUT | spring.lifecycle.timeout-per-shutdown-phase | default: 30s |
| SLA_TIMER_MODE | sla.timer.mode | default: poller |
| SPIKE_ENVIRONMENT_HOST_ROUTING | spike.environment.host-routing | default: auto |
| SPIKE_IDENTITY_MODE | spike.identity.mode | default: oidc |
| SPRING_DATASOURCE_PASSWORD | spring.datasource.password | default: empty |
| SPRING_DATASOURCE_URL | spring.datasource.url | default: empty |
| SPRING_DATASOURCE_USERNAME | spring.datasource.username | default: empty |
| TENANT_BURST | spike.reliability.tenant-burst | default: 1000 |
| TENANT_REQUESTS_PER_MINUTE | spike.reliability.tenant-requests-per-minute | default: 6000 |
| TENANT_SECRET_ENCRYPTION_KEY_ID | spike.secrets.tenant.encryption-key-id | default: current |
| TENANT_SECRET_ENCRYPTION_KEY_REF | spike.secrets.tenant.encryption-key-ref | default: empty |
| TENANT_SECRET_PREVIOUS_KEY_ID | spike.secrets.tenant.previous-key-id | default: previous |
| TENANT_SECRET_PREVIOUS_KEY_REF | spike.secrets.tenant.previous-key-ref | default: empty |
| TOMCAT_ACCEPT_COUNT | server.tomcat.accept-count | default: 100 |
| TOMCAT_THREADS_MAX | server.tomcat.threads.max | default: 200 |
| TRACING_SAMPLING_PROBABILITY | management.tracing.sampling.probability | default: 0.1 |
| VAULT_ADDR | spike.secrets.vault.address | default: empty |
| VAULT_ENABLED | spike.secrets.vault.enabled | default: false |
| VAULT_MOUNT | spike.secrets.vault.mount | default: secret |
| VAULT_NAMESPACE | spike.secrets.vault.namespace | default: empty |
| VAULT_PATH_PREFIX | spike.secrets.vault.path-prefix | default: empty |
| VAULT_TOKEN_REF | spike.secrets.vault.token-ref | default: empty |
<!-- ENV-INVENTORY:END -->

## Production fail-closed contract (L60)
- No explicit profile = prod (spring.profiles.default=prod, T5
  2027-01-01); Docker also sets SPRING_PROFILES_ACTIVE=prod and
  Terraform sets postgres -- ProdConfigGuard treats prod and
  postgres-without-dev identically. Local dev opts in explicitly:
  SPRING_PROFILES_ACTIVE=dev. Tests get dev as surefire default.
- prod refuses to start with: identity mode other than oidc,
  insecure session cookie, missing session encryption key reference
  (secret://), missing AUDIT_DIFF_HMAC_KEY, dev seed directory,
  sample seed enabled. Local dev profile is unchanged.

## Bootstrap secrets (L62)
First credential per environment is provisioned out-of-band by the
operator (never committed): Vault token / AWS keys / Azure client
secret are themselves env references (VAULT_TOKEN_REF,
COGNITO_SECRET_KEY_REF, ...); application secrets are secret://
references resolved via the secret store. No bootstrap secret may
be added to the repo, image, or pipeline logs; credential-scan is
the gate.

Bootstrap order for a new environment (each step fail-closed):
1. Provision DB + datasource env (SPRING_DATASOURCE_*); password
   from the cloud secret manager, never a file.
2. Generate session + tenant KEKs in the secret store; set
   IDENTITY_SESSION_ENCRYPTION_KEY_REF / TENANT_SECRET_ENCRYPTION_KEY_REF
   to secret:// references (prod refuses to boot without them).
3. Set AUDIT_DIFF_HMAC_KEY (prod refuses to boot without it).
4. Configure OIDC issuer + client id; client secret as secret://.
5. Boot with SPRING_PROFILES_ACTIVE=prod; health UP + login smoke
   before traffic. First admin comes from the IdP group mapping,
   never a seeded dev user (dev seed is dev-profile only).

## Rotation (L62)
Session encryption: set new spike.identity.session.encryption-key-ref
+ key-id, keep previous-key-ref/previous-key-id readable during the
window, then drop the previous ref after sessions expire. Audit
HMAC: rotate AUDIT_DIFF_HMAC_KEY during a maintenance window; old
diff hashes remain verifiable only with the old key, so record the
rotation point in the audit log. Tenant/platform keys follow the
secret store TTL/fingerprint mechanics; runbook ownership and
rotation cadence are an operator policy decision (decision-blocked).

Rotation checklist (per secret): create new version in store ->
point the secret:// reference/key-id at it -> keep previous
readable for the overlap window (session TTL / cache TTL 300s) ->
verify health + audit trail shows no secret-resolution failures ->
revoke old version -> record rotation point (who/when/what) in the
ops log. Database password: rotate in cloud secret manager, roll
tasks, verify pool reconnects. OIDC client secret: dual-secret
window at the IdP, then drop the old one.

## Gates and triggers (L63/L64, no GitHub CI by owner decision)
- ci/pipeline.sh on local/EC2 is the pipeline; TEST_TIER=release is
  the non-downgradable release gate.
- ci/supplychain-gate.py (lock/license/integrity + SBOM inventory),
  ci/bundle-budget.py (gzip budget ratchet), credential-scan.
- Opt-in pre-push trigger: ci/install-hooks.sh. A mandatory
  server-side trigger would need a policy decision (no GitHub CI).
