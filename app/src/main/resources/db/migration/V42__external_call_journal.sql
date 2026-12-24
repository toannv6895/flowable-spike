-- Core generic GĐ4 lát D (Dev D): journal gọi ngoài + UNKNOWN +
-- đối soát. Thiết kế core-gd4-design/03, điều khoản QA đối kháng
-- F3-F7/F12/F16/F17 (core-gd4-qa-gd5-design-20261224/01).
-- Integrator GĐ4 đánh số V42 (chuỗi V39 outbox, V40 delivery/
-- đăng ký, V41 chiếu, V42 journal).
--
-- Nguyên tắc: ý định ghi cùng giao dịch nghiệp vụ (PREPARED),
-- CAS PREPARED->SENT một người thắng trước khi gửi (F4), timeout/
-- đáp ứng không rõ -> UNKNOWN không retry mù (F5), đối soát theo
-- khoá nghiệp vụ/idempotency key (F6), thân yêu cầu đóng băng mã
-- hoá lưu cùng ý định + hash kiểm trước gửi (F7), replay trực
-- tiếp cấm (F3, ép ở tầng dịch vụ), mọi chuyển trạng thái audit.
-- delivery_id không FK tới event_delivery (quyết định integrator
-- GĐ4): journal prepare trực tiếp từ executor không qua delivery
-- vẫn hợp lệ; FK sẽ ép luồng delivery-trước chưa thi công và phá
-- hợp đồng prepare hiện tại. Đối soát theo delivery_id vẫn qua
-- unique; thêm FK là carry-over khi luồng externalCall qua relay
-- đóng băng.
create table external_call_journal (
    id              uuid primary key,  -- UUIDv7 sinh ở app
    tenant_id       text not null,
    delivery_id     uuid not null,
    destination_key text not null,  -- đích allowlist, khoá mờ với core
    operation_key   text not null,
    business_key    text not null,  -- khoá nghiệp vụ đối soát phía đích
    idempotency_key text not null,  -- chứa danh tính ý định (F12)
    request_hash    text not null,  -- sha256 hex thân yêu cầu đóng băng
    content_type    text not null default 'application/json',
    status          text not null check (status in
                      ('PREPARED', 'SENT', 'CONFIRMED', 'UNKNOWN',
                       'FAILED_FINAL', 'RECONCILED')),
    attempts        int  not null default 0 check (attempts >= 0),
    reconcile_attempts int not null default 0
                      check (reconcile_attempts >= 0),
    reconcilable    boolean not null default false,
    idempotency_enforced boolean not null default false,
    reconcile_late_window_seconds bigint not null default 0
                      check (reconcile_late_window_seconds >= 0),
    send_claimed_by text,
    reconcile_claimed_by text,
    reconcile_claim_expires_at timestamptz,
    next_attempt_at timestamptz not null,
    next_reconcile_at timestamptz,
    first_not_found_at timestamptz,
    provider_ref    text,
    resolution      text check (resolution is null or resolution in
                      ('confirmed_by_provider', 'not_received_resent',
                       'manual_confirmed', 'manual_reversed',
                       'abandoned', 'rejected_final',
                       'not_sent_exhausted', 'hash_mismatch')),
    resolved_by     text,
    resolution_reason text,
    last_error      text,  -- chỉ mã lỗi đã khử nhạy cảm, không thân đáp ứng
    execution_id    uuid,
    correlation_id  uuid not null,
    version         bigint not null default 0,
    prepared_at     timestamptz not null,
    sent_at         timestamptz,
    unknown_since   timestamptz,
    resolved_at     timestamptz,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    constraint uq_external_call_idem
        unique (tenant_id, destination_key, idempotency_key),
    constraint uq_external_call_delivery unique (delivery_id),
    check (status <> 'UNKNOWN' or unknown_since is not null),
    check ((status in ('CONFIRMED', 'FAILED_FINAL', 'RECONCILED'))
           = (resolved_at is not null))
);
create index ix_external_call_due
    on external_call_journal (next_attempt_at, prepared_at)
    where status = 'PREPARED';
create index ix_external_call_unknown
    on external_call_journal (tenant_id, status, prepared_at)
    where status in ('SENT', 'UNKNOWN');
create index ix_external_call_reconcile_due
    on external_call_journal (next_reconcile_at, prepared_at)
    where status = 'UNKNOWN' and reconcilable;
create index ix_external_call_tenant_status
    on external_call_journal (tenant_id, status, prepared_at desc);

-- Thân yêu cầu đóng băng (F7): mã hoá AES-256-GCM ở ứng dụng,
-- khoá ngoài DB; TTL theo journal, chỉ dọn khi đã kết thúc.
create table external_call_request_body (
    journal_id uuid primary key
        references external_call_journal(id),
    tenant_id  text not null,
    ciphertext bytea not null,  -- nonce 12B || AES-GCM(body)
    encryption text not null check (encryption = 'AES-256-GCM'),
    body_hash  text not null,
    expires_at timestamptz not null,
    created_at timestamptz not null
);
create index ix_external_call_body_expiry
    on external_call_request_body (expires_at);

-- Audit mọi chuyển trạng thái, chỉ-ghi-thêm.
create table external_call_journal_audit (
    id          uuid primary key,
    journal_id  uuid not null references external_call_journal(id),
    tenant_id   text not null,
    from_status text,
    to_status   text not null,
    actor_id    text not null,
    reason      text,
    detail_code text,
    created_at  timestamptz not null default now()
);
create index ix_external_call_audit_journal
    on external_call_journal_audit (journal_id, created_at, id);

create or replace function external_call_audit_append_only()
    returns trigger language plpgsql as $$
begin
    raise exception 'external_call_journal_audit is append-only: % denied',
        tg_op using errcode = 'raise_exception';
end $$;
create trigger trg_external_call_audit_append_only
    before update or delete on external_call_journal_audit
    for each row execute function external_call_audit_append_only();

-- Nội dung ý định bất biến sau PREPARED (thiết kế 03 §2.4):
-- payload đổi = ý định mới, journal mới.
create or replace function external_call_intent_immutable()
    returns trigger language plpgsql as $$
begin
    if new.tenant_id <> old.tenant_id
       or new.delivery_id <> old.delivery_id
       or new.destination_key <> old.destination_key
       or new.operation_key <> old.operation_key
       or new.business_key <> old.business_key
       or new.idempotency_key <> old.idempotency_key
       or new.request_hash <> old.request_hash
       or new.content_type <> old.content_type
       or new.correlation_id <> old.correlation_id
       or new.prepared_at <> old.prepared_at
       or (new.execution_id is distinct from old.execution_id) then
        raise exception 'external_call_journal intent is immutable'
            using errcode = 'raise_exception';
    end if;
    return new;
end $$;
create trigger trg_external_call_intent_immutable
    before update on external_call_journal
    for each row execute function external_call_intent_immutable();

-- Nội dung thân bất biến; chỉ expires_at được sửa (gia hạn/rút
-- giữ liệu là quyết định vận hành, không đổi byte sẽ gửi).
create or replace function external_call_body_immutable()
    returns trigger language plpgsql as $$
begin
    if new.journal_id <> old.journal_id
       or new.tenant_id <> old.tenant_id
       or new.ciphertext <> old.ciphertext
       or new.encryption <> old.encryption
       or new.body_hash <> old.body_hash
       or new.created_at <> old.created_at then
        raise exception 'external_call_request_body is immutable'
            using errcode = 'raise_exception';
    end if;
    return new;
end $$;
create trigger trg_external_call_body_immutable
    before update on external_call_request_body
    for each row execute function external_call_body_immutable();
