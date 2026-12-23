-- Escalation scheduler fairness/claim (S4): a due clock stays due
-- until it closes, so the scan must rotate instead of re-picking
-- the lowest ids forever, and exactly one node may evaluate a
-- clock at a time.
--   last_escalation_scan_at  round-robin order (null = never scanned)
--   escalation_claimed_until claim lease; expired leases are
--                            reclaimable, so a dead node cannot
--                            wedge a clock.
alter table sla_ml_clock add column escalation_claimed_until timestamp with time zone;
alter table sla_ml_clock add column last_escalation_scan_at timestamp with time zone;
create index idx_sla_ml_clock_escalation_scan
    on sla_ml_clock (state, last_escalation_scan_at, id);
