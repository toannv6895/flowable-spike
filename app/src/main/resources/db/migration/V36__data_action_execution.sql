-- Core generic GĐ2 lát executor (ADR-0003): execution record +
-- idempotency. Hàng execution chèn 'running' đầu giao dịch thi
-- hành, đóng 'succeeded' cùng giao dịch với mọi hiệu ứng/change
-- log; lần chạy bị chặn rollback toàn bộ (không hàng failed, khoá
-- không bị tiêu). Trùng (tenant, action, key) đồng thời chờ unique
-- index tới khi giao dịch đầu commit/rollback, rồi replay/conflict
-- theo payload_hash.
create table data_action_execution (
    id              uuid primary key,  -- UUIDv7 sinh ở app
    tenant_id       text not null,
    action_key      text not null,
    action_version  int  not null,
    idempotency_key text not null,
    payload_hash    text not null,
    actor_id        text not null,
    source          text not null check (source in
                      ('ui', 'api', 'process', 'agent', 'import',
                       'migration')),
    target_type_key text,
    target_id       uuid,
    status          text not null check (status in
                      ('running', 'succeeded')),
    result_json     jsonb,
    correlation_id  text,
    started_at      timestamptz not null,
    finished_at     timestamptz,
    expires_at      timestamptz not null,
    constraint uq_data_action_execution_idem
        unique (tenant_id, action_key, idempotency_key)
);
create index ix_data_action_execution_target
    on data_action_execution
       (tenant_id, target_type_key, target_id, started_at desc);
create index ix_data_action_execution_expiry
    on data_action_execution (expires_at) where status = 'succeeded';
