-- F-5-12 (S1): one pending deadline override per clock, enforced
-- in the database, not only in the service. pending_clock_key is
-- the clock_id exactly while the override is PENDING and null once
-- decided; the unique index then admits at most one pending row
-- per clock (same pattern as uq_sla_ml_pause_open in V25, portable
-- across PostgreSQL and the H2 dev profile, unlike a partial index).

alter table sla_ml_override add column pending_clock_key bigint;

-- Backfill only the earliest pending row per clock. A database that
-- already holds several pending overrides for one clock (possible
-- before this fix) keeps the extra rows decidable instead of
-- failing the migration; the service check blocks any new pending
-- request while any of them is still PENDING, and each decide
-- clears its key, so the set drains to the invariant.
update sla_ml_override
   set pending_clock_key = clock_id
 where state = 'PENDING'
   and id = (select min(other.id) from sla_ml_override other
              where other.tenant_id = sla_ml_override.tenant_id
                and other.clock_id = sla_ml_override.clock_id
                and other.state = 'PENDING');

create unique index uq_sla_ml_override_pending
    on sla_ml_override (pending_clock_key);
