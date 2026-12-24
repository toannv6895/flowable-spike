-- Core generic GĐ4 (Dev B relay/dedup, integrator đánh số V40):
-- event_delivery + event_inbox + đăng ký người tiêu thụ tối thiểu.
-- event_outbox và trigger chỉ-ghi-thêm do V39 (lát A) sở hữu —
-- bản lát B tự tạo bảng/hàm đó để đứng độc lập đã được integrator
-- gỡ, tránh thay hàm append-only làm mất ngoại lệ khử nhạy cảm
-- hồi tố F10 của V39.
--
-- F12: PK inbox và unique delivery mang tenant_id (consumer_key
-- chỉ duy nhất theo tenant). F1: delivery FAILED vẫn chặn thứ tự
-- perAggregate (ép trong SQL claim của relay). F2: attempts tăng
-- tại thời điểm claim (SQL relay), handler giết JVM vẫn cháy một
-- lượt và crash-loop vào DLQ.
create table event_delivery (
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
create index ix_delivery_due
    on event_delivery (status, next_attempt_at, created_at);
create index ix_delivery_order
    on event_delivery (tenant_id, consumer_key, ordering_key, created_at)
    where status in ('PENDING','SENDING','FAILED');

-- Inbox người tiêu thụ: khử trùng hiệu ứng đúng một lần cho
-- người tiêu thụ nội bộ. Hàng inbox commit cùng giao dịch hiệu
-- ứng (F8); phát lại cùng (tenant, consumer, event) là no-op trả
-- result_ref đã ghi.
create table event_inbox (
    tenant_id text not null,
    consumer_key text not null,
    event_id uuid not null,
    processed_at timestamp(6) with time zone not null default now(),
    result_ref text,
    primary key (tenant_id, consumer_key, event_id)
);

-- Đăng ký người tiêu thụ tối thiểu (thiết kế 01 §4, integrator
-- GĐ4): fan-out ghi delivery cùng giao dịch nguồn theo đăng ký
-- đang bật của tenant khớp event_type (+ aggregate_type_key nếu
-- khai). Sửa đăng ký chỉ áp cho sự kiện sinh sau; delivery đã
-- sinh giữ nguyên đích. Trần governor 32 đăng ký bật/loại sự
-- kiện/tenant ép ở dịch vụ đăng ký. Filter biểu thức, maxAttempts
-- theo đăng ký và bề mặt HTTP/UI là carry-over tuyên bố.
create table event_consumer_registration (
    tenant_id text not null,
    consumer_key text not null,
    consumer_kind text not null check (consumer_kind in
        ('eventRegistry', 'automation', 'projection',
         'externalCall', 'processSignal')),
    event_types jsonb not null,
    aggregate_type_key text,
    ordering text not null default 'perAggregate'
        check (ordering in ('perAggregate', 'none')),
    enabled boolean not null default true,
    version bigint not null default 1,
    created_by text not null,
    updated_by text not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    primary key (tenant_id, consumer_key)
);
create index ix_event_consumer_registration_tenant
    on event_consumer_registration (tenant_id, enabled);
