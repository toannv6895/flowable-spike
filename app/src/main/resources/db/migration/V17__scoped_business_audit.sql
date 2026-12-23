-- Scoped business audit (Enterprise audit-instance semantics,
-- docs: audit-trail theo scope case/process + custom scope):
-- unified_audit gains the scope columns instead of a separate table,
-- so scoped entries share the transactional outbox -> Quickwit
-- projection with system audit. Deploy order V15 -> V16 -> V17.
-- All columns nullable: pre-V17 rows and plain system audit rows have
-- no scope. payload_json is the structured business payload (already
-- redacted by UnifiedAuditService before insert); text matches the
-- entity columnDefinition on H2 and PostgreSQL. No new timestamp
-- column: creation time stays created_at
-- (timestamp(6) with time zone / Instant, V16 pattern).
-- Entries are immutable: no update/delete path in the API.
alter table unified_audit add column scope_type varchar(255);
alter table unified_audit add column scope_id varchar(255);
alter table unified_audit add column sub_scope_id varchar(255);
alter table unified_audit add column scope_definition_id varchar(255);
alter table unified_audit add column audit_type varchar(255);
alter table unified_audit add column sub_type varchar(255);
alter table unified_audit add column payload_json text;
alter table unified_audit add column correlation_id varchar(255);
create index idx_unified_audit_scope
    on unified_audit (tenant_id, scope_type, scope_id, created_at);
create index idx_unified_audit_correlation
    on unified_audit (tenant_id, correlation_id);
