-- Core generic GD4 (Dev B relay/dedup): event_outbox contract per
-- docs/core-generic/gd4-design/02-schema-relay.md, with QA F1/F2/F8/F12/F17
-- clauses applied. event_outbox is the append-only intent written in the
-- source transaction (Dev A owns the write gate); this migration only
-- creates the tables when absent so the relay slice is self-contained.
-- Integrator: if another GD4 slice lands its own V39, renumber this file;
-- the "if not exists" guards make table creation idempotent either way.
--
-- F12: event_inbox PK and event_delivery unique carry tenant_id
-- (consumer_key is only unique per tenant).
-- F1: FAILED deliveries keep blocking per-aggregate order (enforced in
-- the relay claim SQL, not here).
-- F2: attempts is incremented at claim time (relay SQL), so a handler
-- that kills the JVM still burns an attempt and crash-loops reach DLQ.
create table if not exists event_outbox (
    id uuid primary key,
    seq bigserial not null,
    tenant_id text not null,
    event_type text not null,
    schema_version int not null default 1,
    aggregate_type_key text,
    aggregate_id uuid,
    aggregate_version bigint,
    execution_id uuid,
    causation_id uuid,
    correlation_id uuid not null,
    depth int not null default 0,
    actor_id text not null,
    actor_source text not null,
    payload jsonb not null,
    payload_hash text not null,
    occurred_at timestamp(6) with time zone not null,
    created_at timestamp(6) with time zone not null default now()
);
create index if not exists ix_outbox_tenant_seq
    on event_outbox (tenant_id, seq);
create index if not exists ix_outbox_aggregate
    on event_outbox (tenant_id, aggregate_id, seq);

-- Append-only guard (design 02 section 1): intent rows never change
-- after commit; replay reuses the same event_id/payload (E2). Retention
-- purge runs under a separate ops role that drops/disables this trigger
-- explicitly; the application role must never update/delete.
create or replace function event_outbox_append_only() returns trigger as $$
begin
    raise exception 'event_outbox is append-only';
end;
$$ language plpgsql;
drop trigger if exists trg_event_outbox_append_only on event_outbox;
create trigger trg_event_outbox_append_only
    before update or delete on event_outbox
    for each row execute function event_outbox_append_only();

create table if not exists event_delivery (
    id uuid primary key,
    event_id uuid not null references event_outbox(id),
    tenant_id text not null,
    consumer_key text not null,
    consumer_kind text not null,
    ordering_key text,
    status text not null check (status in
        ('PENDING','SENDING','SENT','FAILED','SKIPPED')),
    attempts int not null default 0,
    next_attempt_at timestamp(6) with time zone not null default now(),
    lease_until timestamp(6) with time zone,
    claimed_by text,
    last_error text,
    sent_at timestamp(6) with time zone,
    created_at timestamp(6) with time zone not null default now(),
    updated_at timestamp(6) with time zone not null default now(),
    unique (tenant_id, event_id, consumer_key)
);
create index if not exists ix_delivery_due
    on event_delivery (status, next_attempt_at, created_at);
create index if not exists ix_delivery_order
    on event_delivery (tenant_id, consumer_key, ordering_key, created_at)
    where status in ('PENDING','SENDING','FAILED');

-- Consumer inbox: exactly-once effect dedup for internal consumers.
-- The inbox row commits in the same transaction as the effect (F8);
-- a redelivery of the same (tenant, consumer, event) is a no-op that
-- returns the recorded result_ref.
create table if not exists event_inbox (
    tenant_id text not null,
    consumer_key text not null,
    event_id uuid not null,
    processed_at timestamp(6) with time zone not null default now(),
    result_ref text,
    primary key (tenant_id, consumer_key, event_id)
);
