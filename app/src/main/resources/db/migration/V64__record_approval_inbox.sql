-- Hàng đợi duyệt generic cho bản ghi + hộp thư thông báo nội bộ:
-- khai báo duyệt theo tenant (nội dung ở definition_json), liên kết
-- bản ghi <-> việc Work, thông báo in-app idempotent theo dedup_key.
create table record_approval_binding (
    tenant_id       text not null,
    binding_key     text not null,
    type_key        text not null,
    definition_json text not null,
    updated_at      timestamp not null,
    updated_by      text not null,
    primary key (tenant_id, binding_key)
);

create table record_approval_task (
    tenant_id          text not null,
    binding_key        text not null,
    record_id          text not null,
    task_id            text not null,
    state              text not null check (state in ('OPEN', 'CLOSED')),
    last_record_status text,
    creator_id         text,
    approver_users     text,
    due_at             timestamp,
    created_at         timestamp not null,
    updated_at         timestamp not null,
    primary key (tenant_id, binding_key, record_id)
);

create unique index uq_record_approval_task_task
    on record_approval_task (task_id);

create table in_app_notification (
    id                text primary key,
    tenant_id         text not null,
    recipient_user_id text not null,
    kind              text not null,
    title             text not null,
    body              text,
    link_kind         text,
    link_id           text,
    dedup_key         text,
    created_at        timestamp not null,
    read_at           timestamp
);

create unique index uq_in_app_notification_dedup
    on in_app_notification (tenant_id, dedup_key);

create index ix_in_app_notification_inbox
    on in_app_notification (tenant_id, recipient_user_id, created_at desc);
