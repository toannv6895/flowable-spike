-- Multilevel SLA hardening (QA1/QA2/architect fix round):
-- race-proof invariants as database constraints, scope-aware
-- notification dedupe, one-time urgency boost ledger, optimistic
-- locking on deadline overrides. V21 tables stay untouched otherwise.

-- One active run per (tenant, subject, level, scope): active_key is
-- non-null exactly while RUNNING/PAUSED, null once closed.
alter table sla_ml_clock add column active_key varchar(1024);
alter table sla_ml_clock add column boosted_milestones varchar(512);
update sla_ml_clock
   set active_key = tenant_id || '|' || subject_id || '|' || clock_level
                    || '|' || scope_key
 where state in ('RUNNING', 'PAUSED');
create unique index uq_sla_ml_clock_active on sla_ml_clock (active_key);
create index idx_sla_ml_clock_due
    on sla_ml_clock (state, deadline_at);

-- One open pause per clock.
alter table sla_ml_pause add column open_clock_key bigint;
update sla_ml_pause set open_clock_key = clock_id where ended_at is null;
create unique index uq_sla_ml_pause_open on sla_ml_pause (open_clock_key);

-- Override decided exactly once (optimistic lock).
alter table sla_ml_override add column version bigint not null default 0;

-- Notification dedupe includes the scope: parallel stages of one
-- case no longer dedupe each other's escalation away.
alter table sla_ml_notification add column scope_key varchar(256);
update sla_ml_notification n
   set scope_key = (select c.scope_key from sla_ml_clock c
                     where c.id = n.clock_id);
update sla_ml_notification set scope_key = '' where scope_key is null;
alter table sla_ml_notification alter column scope_key set not null;
alter table sla_ml_notification
    drop constraint uq_sla_ml_notification_dedupe;
alter table sla_ml_notification
    add constraint uq_sla_ml_notification_dedupe unique
        (tenant_id, subject_id, clock_level, scope_key, milestone,
         recipient, window_key);
