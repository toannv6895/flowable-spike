-- Core generic GĐ4 (Dev A, lát outbox ghi ý định): bảng
-- event_outbox ghi cùng giao dịch với thay đổi bản ghi/hành động
-- canonical (kế hoạch §3.6 + phụ lục chiếu; thiết kế gd4-design
-- 01/02). Lát này chỉ ghi ý định sự kiện chuẩn; relay/delivery/
-- inbox/journal là lát sau, không hứa phát đúng một lần ở đây.
-- Chỉ profile postgres (Flyway), recordstore JDBC thuần.
--
-- Bất biến: commit thay đổi bản ghi <=> sự kiện chuẩn tồn tại;
-- rollback <=> không sự kiện (cùng giao dịch, cổng store duy nhất
-- qua writeChangeLog + MovementEngine). event_id ổn định cho
-- dedup phía nhận khi relay phát ít nhất một lần. seq là nhãn
-- đối soát/cursor, KHÔNG cam kết thứ tự phát (commit muộn có thể
-- nằm dưới mốc đã thấy; relay quét theo trạng thái delivery).
-- Payload theo allowlist trường projectable + không sensitive
-- (kiểm lại ở writer, không chỉ validator publish); không đổ
-- toàn bộ JSONB. Chỉ-ghi-thêm: trigger chặn UPDATE/DELETE, trừ
-- ngoại lệ tuyên bố rõ cho khử nhạy cảm hồi tố (QA GĐ4 F10):
-- UPDATE payload chỉ khi giao dịch đặt
-- app.event_outbox_desensitize='on' (SET LOCAL, job vận hành
-- admin tenant, ghi audit event_outbox_redaction); DELETE vẫn
-- chặn tuyệt đối ở tầng ứng dụng, dọn giữ liệu là job vai riêng
-- ở lát relay.
-- Integrator GĐ4: chuỗi migration V39 outbox, V40 delivery/
-- inbox/đăng ký, V41 chiếu, V42 journal. event_type thêm
-- externalCall.confirmed/failed (sink journal F16) và
-- actor_source 'system' cho sự kiện hệ thống sinh.

create table event_outbox (
    id                 uuid primary key,  -- event_id, UUIDv7 sinh ở app
    seq                bigserial not null,
    tenant_id          text not null,
    event_type         text not null check (event_type in
                           ('record.created', 'record.updated',
                            'record.deleted', 'record.restored',
                            'record.transitioned',
                            'record.movement.appended',
                            'record.rollup.changed',
                            'externalCall.confirmed',
                            'externalCall.failed')),
    schema_version     int  not null default 1
                           check (schema_version >= 1),
    aggregate_type_key text,
    aggregate_id       uuid,
    aggregate_version  bigint,  -- row_version sau thay đổi (nếu có)
    execution_id       uuid,    -- data_action_execution sinh sự kiện
    causation_id       uuid,    -- sự kiện gây ra execution (tự động hoá)
    correlation_id     uuid not null,
    depth              int  not null default 0 check (depth >= 0),
    actor_id           text not null,
    actor_source       text not null check (actor_source in
                           ('ui', 'api', 'process', 'automation',
                            'schedule', 'agent', 'import', 'migration',
                            'system')),
    payload            jsonb not null,
    payload_hash       text not null,  -- sha256: trên payload chuẩn hoá
    occurred_at        timestamptz not null,
    created_at         timestamptz not null
);

create index ix_event_outbox_tenant_seq
    on event_outbox (tenant_id, seq);
create index ix_event_outbox_aggregate
    on event_outbox (tenant_id, aggregate_id, seq)
    where aggregate_id is not null;
create index ix_event_outbox_execution
    on event_outbox (tenant_id, execution_id)
    where execution_id is not null;
create index ix_event_outbox_type_seq
    on event_outbox (tenant_id, event_type, seq);

create or replace function event_outbox_append_only()
    returns trigger language plpgsql as $$
begin
    if tg_op = 'UPDATE'
            and current_setting('app.event_outbox_desensitize', true)
                = 'on'
            and new.id = old.id and new.seq = old.seq
            and new.tenant_id = old.tenant_id
            and new.event_type = old.event_type
            and new.aggregate_id is not distinct from old.aggregate_id
            and new.execution_id is not distinct from old.execution_id
            and new.actor_id = old.actor_id
            and new.occurred_at = old.occurred_at then
        return new;
    end if;
    raise exception 'event_outbox is append-only: % denied', tg_op
        using errcode = 'raise_exception';
end $$;

-- Audit khử nhạy cảm hồi tố (F10): ai, phạm vi nào, bao nhiêu
-- sự kiện đã quét/sửa. Không chứa giá trị đã khử.
create table event_outbox_redaction (
    id            uuid primary key,
    tenant_id     text not null,
    scope_kind    text not null check (scope_kind in
                      ('field', 'record')),
    type_key      text,
    field_key     text,
    aggregate_id  uuid,
    events_scanned bigint not null default 0,
    events_redacted bigint not null default 0,
    actor_id      text not null,
    reason        text not null,
    created_at    timestamptz not null
);
create index ix_event_outbox_redaction_tenant
    on event_outbox_redaction (tenant_id, created_at);

create trigger trg_event_outbox_append_only
    before update or delete on event_outbox
    for each row execute function event_outbox_append_only();
