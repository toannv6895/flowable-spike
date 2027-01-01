# Reliability / capacity runbook (fix-all T4, 2027-01-01)

Own-decision defaults (reversible, env-tunable); no prod deploy in
this change. Adopt-vs-build: bucket4j 8.23 / resilience4j 2.4
(Apache-2.0, maintained, checked 2027-01-01) evaluated and not
adopted yet — single-JVM token bucket + backoff primitives live in
`kernel.concurrent` with tests; swap to bucket4j when a clustered
limit is needed or supply-chain pinning (T5) lands.

## Envelope (L69/L70/L75/L76/L79)
- Scheduler pool 8 (`SCHEDULING_POOL_SIZE`), await-termination 20s;
  20 @Scheduled methods, 1s SLA poller keeps a thread under load.
- DB deadlines on every pooled PostgreSQL connection:
  statement_timeout 30s (`DB_STATEMENT_TIMEOUT_MS`), lock_timeout
  5s, idle_in_transaction 60s; JPA query timeout 30s. Long batch
  jobs must raise per-session explicitly, never silently.
- Load-shed: global concurrent cap 160 (`MAX_CONCURRENT_REQUESTS`)
  + per-tenant 6000 req/min, burst 1000 (`TENANT_*`); shed = 429 +
  Retry-After, health/prometheus never shed. Single-JVM limit:
  effective tenant limit = tasks x configured.
- Retry: Flowable failed-job wait 5s (system property
  `spike.reliability.failed-job-wait-seconds`), identity-sync
  backoff 5s exponential+jitter, audit/email outbox exponential+
  jitter, AWS SDK apiCallTimeout 30s / attempt 10s / 2 retries.
- Shutdown: graceful in all profiles, phase timeout 30s
  (`SHUTDOWN_PHASE_TIMEOUT`); readiness = readinessState+db,
  liveness = livenessState only.
- Aggregate budget (L71): max 20 measures, 1000 groups,
  `truncated=true` instead of silent cut, group value cap 2000.

## Recovery (L78)
- Email: QUEUED/FAILED rows auto-retry (30s poll, batch 50,
  max 5 attempts, backoff 30s..1h jitter); poison exhausts to
  terminal FAILED; manual retry endpoint unchanged. Mail disabled
  burns no attempts.
- Audit outbox: batch ingest failure bisects per-row; good rows
  SENT, only poison reschedules/FAILED.

## Migration / rollback (L66)
Flyway migrations are forward-only and must stay expand-only
(additive nullable/defaulted columns, IF NOT EXISTS indexes) so
the previous app version runs against the new schema. Rollback =
previous artifact (deploy-staging.sh rollback / ECS task def) +
schema stays; data rollback = restore pg_dump taken before the
migration. Drill evidence: evidence-fixall-t4 (migrate -> dump ->
V86 -> restore -> verify marker + schema version). Never edit an
applied migration; renumber on collision.

## Capacity (L80)
Measured with tools/reliability/loadtest.py against an isolated
stack; numbers with denominator live in evidence-fixall-t4.
Re-measure after any envelope change; do not assert capacity
without req/s + p95 + RAM + error mix at a stated concurrency.
