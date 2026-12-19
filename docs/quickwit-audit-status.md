# Quickwit audit projection — status

Implemented and deployed on AWS dev 2026-12-19: backend outbox +
relay + search/aggregations/stats APIs + Hub index status/rebuild +
metastore bootstrap (code; backend image redeploy is the other
chat's total-redeploy batch, Flyway order V15 -> V16), plus infra:
one ECS Fargate Quickwit 0.9.3 task (512 CPU / 2048 MiB, private
subnet, no public IP/ALB), splits on S3, metastore database
`quickwit_metastore` on the existing RDS, Cloud Map
`quickwit.orchestrate-dev.local:7280`, image mirrored to ECR.
Added cost ~27 USD/month. Frontend audit search UI shipped
2026-12-19 in Hub > Audit (`AuditSearchPanel`): filters
(q/category/action/actor/outcome/range), by-day/action/outcome
aggregations, detail panel, source badge (Quickwit/PostgreSQL),
index status dot + pending + rebuild, CSV/JSON export, VI/EN.
Screenshot evidence (fixture API, exact contract) in goal files
`evidence-quickwit-audit-ui-2026-12-19/`.

AWS evidence (2026-12-19, `infra/quickwit-verify.py` one-off task
inside the VPC, marker m20261219111655): health readyz true; strict
index `audit-events-v1` created with config version 0.9; ingest
3 docs, 0 rejected; search tenant verify-a = 2, verify-b = 1,
cross-tenant probe = 0; aggregation by tenant 2/1 and by day = 3;
describe 3 published docs / 1 split on S3. Recover level (a):
Quickwit task killed, ECS replaced it (~110 s), same searches
returned 2/1/0. Image then switched Docker Hub -> ECR mirror and
searches still returned 2/1/0.

## Architecture

```
UnifiedAuditService.record()          (REQUIRES_NEW, detail redacted)
  └─ unified_audit row  ── same tx ──► audit_outbox row (PENDING, payload_json)
                                            │
AuditOutboxRelay (@Scheduled → 1-thread executor)
  claim PENDING→SENDING (conditional UPDATE, no SKIP LOCKED)
  ensureIndex (GET, 404 → POST create, config 0.9 → fallback 0.7)
  POST /api/v1/audit-events-v1/ingest?commit=wait_for (NDJSON)
  → SENT | backoff 5s·2^n cap 5m → FAILED after maxAttempts
                                            │
Quickwit 0.9.3 (private REST)  index audit-events-v1 (strict mapping)
```

- **Source of truth is PostgreSQL** (`unified_audit`). Quickwit is a
  rebuildable projection: lose the index, run rebuild, lose nothing.
- **Delivery is at-least-once.** A crash between ingest-commit and
  mark-SENT re-sends the batch; Quickwit may hold duplicates. Reads
  dedupe on `event_id` (`unified-audit-<id>`); aggregation counts
  from Quickwit can therefore over-count — exact KPI always comes
  from PostgreSQL (`/api/audit/stats`).
- **Tenant isolation is backend-enforced.** Every Quickwit query
  starts with a mandatory escaped `tenant_id:` term; every SQL
  fallback binds `tenant_id = ?`. Tenant comes from caller identity,
  never a request parameter. User filter values are escaped so query
  syntax cannot widen a search beyond the caller's tenant.
- **Capture ≠ enabled.** `capture-enabled` (default on) writes
  outbox rows in the audit transaction even while Quickwit reads are
  disabled, so switching Quickwit on later has no gap. Historical
  rows from before capture are queued by rebuild (V16 has no SQL
  backfill — payloads are built by the backend document mapper).
- **Fallback:** enabled-but-unreachable/erroring Quickwit → reads
  degrade to PostgreSQL with `degraded=true`. Disabled by config →
  PostgreSQL with `degraded=false` (intended source, not a failure).

## Index document (strict mapping)

Fields: `event_id` (raw, fast), `audit_id` (u64, fast),
`occurred_at` (datetime rfc3339, ms precision, fast,
timestamp_field), `tenant_id`/`category`/`action`/`actor_type`/
`actor_id`/`resource_type`/`resource_id`/`outcome` (raw, fast),
`detail` (text, default tokenizer, record=position),
`correlation_id` (raw; in mapping, not emitted yet),
`attributes` (json, raw; currently `{}`).
Tag fields: `tenant_id`, `category`, `outcome`.
Commit timeout 10s; retention `<retention-days> days`, daily
schedule. Null fields are omitted from documents. Detail is the
already-redacted text from `UnifiedAuditService`.

## API

| Endpoint | Gate | Notes |
|---|---|---|
| `GET /api/audit/search` | admin / access-identity-admin / access-hub / system | filters: category, action, actor, resourceType, resourceId, outcome, q (plain text over detail), from, to, limit (≤500), offset (≤9900) → `{items, source, degraded, hasMore}` |
| `GET /api/audit/aggregations` | same | `{source, degraded, byDay, byAction, byOutcome}`; Quickwit terms/date_histogram(1d) or PG group-by |
| `GET /api/audit/stats` | same | exact PostgreSQL counts `{source:postgres, exact:true, total, byCategory, byOutcome, byAction}` |
| `GET /api/hub/audit-index` | access-hub / admin (no system bypass) | `{enabled, captureEnabled, relayEnabled, index, reachable, latencyMs, indexDocCount, outbox:{pending, sending, failed, oldestPendingAt, lastSentAt, lagSeconds}}`; outbox counts are caller-tenant, doc count is whole-index (operational). Base URL/secrets never exposed |
| `POST /api/hub/audit-index/rebuild` | access-hub / admin | requeues caller tenant only → `{tenantId, scanned, queued}`; audited as HUB `audit-index.rebuild` |

Search ordering: occurred_at desc, audit_id desc (client-side after
dedup; the relay fetches offset+limit+1+100 hits to absorb
duplicates, so `hasMore` is approximate under heavy duplication).

## Configuration (env)

| Env | Default | Meaning |
|---|---|---|
| `QUICKWIT_ENABLED` | `false` | Quickwit reads + relay on/off |
| `QUICKWIT_CAPTURE_ENABLED` | `true` | write outbox rows with audit |
| `QUICKWIT_BASE_URL` | `http://localhost:7280` | AWS: `http://quickwit.orchestrate-dev.local:7280` |
| `QUICKWIT_INDEX` | `audit-events-v1` | index id |
| `QUICKWIT_RELAY_ENABLED` | `true` | relay on/off (independent of capture) |
| `QUICKWIT_RELAY_POLL_MS` | `2000` | relay poll interval |
| `QUICKWIT_BATCH_SIZE` | `200` | rows per ingest batch |
| `QUICKWIT_MAX_ATTEMPTS` | `10` | then FAILED (rebuild requeues) |
| `QUICKWIT_SEARCH_TIMEOUT_MS` | `2000` | search/describe/health timeout |
| `QUICKWIT_INGEST_TIMEOUT_MS` | `10000` | ingest/index-create timeout |
| `QUICKWIT_SENT_RETENTION_DAYS` | `7` | purge SENT outbox rows |
| `QUICKWIT_RETENTION_DAYS` | `365` | Quickwit index retention |
| `QUICKWIT_METASTORE_BOOTSTRAP_ENABLED` | `false` | create metastore role/db at startup |
| `QUICKWIT_METASTORE_DB` / `QUICKWIT_METASTORE_USER` | `quickwit_metastore` / `quickwit` | identifiers, regex-validated |
| `QUICKWIT_METASTORE_PASSWORD` | — | env only, never a property, never logged |

Metastore bootstrap: async after startup, retries, never crashes
the app. Connects to the `postgres` maintenance DB on the app
datasource host with master credentials; creates/syncs the role
password, creates the database owned by the role, grants all.
Idempotent. Until it succeeds Quickwit retries on its side and the
relay backs off.

## Recovery

- **Quickwit index lost/recreated:** relay re-ensures the index on
  next failure (ensure cache resets on error); then
  `POST /api/hub/audit-index/rebuild` per tenant requeues history.
  Duplicates from re-ingest are deduped at read.
- **FAILED outbox rows:** fix the cause, run rebuild (resets
  SENT/FAILED → PENDING with rebuilt payload).
- **Relay died mid-ingest:** SENDING rows older than 5 min are
  reclaimed to PENDING automatically.
- **Deploy order:** Flyway V15 (governance, other chat) → V16
  (audit_outbox) → backend with capture on → Quickwit up →
  `QUICKWIT_ENABLED=true` → rebuild per tenant for history.

## Partial / not yet

- App logs into Quickwit: deferred (only `unified_audit` today).
- `correlation_id`: in the index mapping, not emitted — the audit
  trail has no correlation id yet. `attributes` is `{}`.
- Existing index mapping drift is not auto-updated: bump the index
  name (`QUICKWIT_INDEX=audit-events-v2`) and rebuild.
- Exact-filter values containing spaces rely on escaped-term query
  parsing; tenant/ids/emails are unaffected in practice.
- Quickwit aggregation counts include at-least-once duplicates;
  use `/api/audit/stats` for exact numbers.
- Backend relay/search against the real Quickwit still needs the
  backend redeploy (V15 -> V16, then rebuild per tenant); until
  then the index holds only the 3 verify marker docs. The REST
  contract itself (config 0.9, precision milliseconds,
  date_histogram) is verified on AWS above.
- The live index was created before the indexer heap cap
  (256 MiB in indexConfig); a recreated index gets the cap. The
  2 GiB default heap is a budget, not an allocation, and audit
  volume is tiny, but recreating the index at redeploy time is
  the clean way to pick the cap up.
- Rebuild is caller-tenant only (no all-tenants admin mode) by
  design; run it once per tenant.
