-- FIX-QA 2027-01-01 (L42 assurance FAIL): erasure must actually run
-- on PostgreSQL. V56 made unified_audit append-only (UPDATE always
-- denied), so DataLifecycleService.executeErasure's anonymising
-- UPDATE could never succeed on the postgres profile (dev H2 has no
-- trigger, and the seeded test mocked the EntityManager, so nobody
-- saw it). Mechanism chosen (trade-off in docs/data-lifecycle.md):
-- a controlled trigger exception mirroring the retention-purge
-- gate -- UPDATE is allowed only inside a transaction that sets
-- spike.audit_erasure='on' (set_config(..., true), transaction
-- local). The application sets it only in executeErasure, behind
-- admin RBAC + tenant fence + legal-hold check, and records every
-- touched row in erasure_redaction in the same transaction so
-- hash-chain verification can tell a registered redaction (skip
-- entry-hash recompute, still check seq gapless + prev-hash
-- linkage + head) from tampering. A tombstone-event-only design
-- was rejected: the personal data would stay in actor/detail/
-- payload and every reader would have to mask it. The GUC is a
-- guardrail against accidental/app-level writes, not a boundary
-- against someone with database write access (they could disable
-- the trigger anyway; same trust level as the purge gate).
create table erasure_redaction (
    id varchar(64) primary key,
    tenant_id varchar(255) not null,
    request_id varchar(64) not null,
    audit_id bigint not null,
    seq bigint,
    redacted_at timestamp not null
);
create index idx_erasure_redaction_tenant_seq
    on erasure_redaction (tenant_id, seq);
create index idx_erasure_redaction_request
    on erasure_redaction (request_id);

create or replace function unified_audit_append_only()
    returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE'
        and current_setting('spike.audit_retention_purge', true)
            = 'on' then
        return old;
    end if;
    if tg_op = 'UPDATE'
        and current_setting('spike.audit_erasure', true)
            = 'on' then
        return new;
    end if;
    raise exception 'unified_audit is append-only: % denied', tg_op
        using errcode = 'raise_exception';
end $$;
