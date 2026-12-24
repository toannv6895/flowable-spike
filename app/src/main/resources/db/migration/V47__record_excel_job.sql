-- Core generic GĐ6 đội C: job Excel xuất/nhập (gd6-design §1.3,
-- §3.3). Một bảng job + kết quả dòng JSONB: file xuất/preview giữ
-- bytea theo expires_at, hết hạn xoá bytes giữ audit/báo cáo.
-- Tải lại kiểm quyền EXPORT + predicate hiện tại ở tầng ứng dụng;
-- bảng không chứa giá trị trường sensitive ngoài chính file actor
-- đã được quyền xuất/nhập.
create table record_excel_job (
    id                 uuid primary key,
    tenant_id          text not null,
    type_key           text not null,
    kind               text not null check (kind in
                       ('EXPORT', 'IMPORT_PREVIEW')),
    status             text not null check (status in
                       ('QUEUED', 'RUNNING', 'DONE', 'FAILED',
                        'CONFIRMED')),
    actor_id           text not null,
    actor_groups       jsonb not null default '[]'::jsonb,
    locale             text not null default 'vi',
    mode               text,
    columns_json       jsonb not null default '[]'::jsonb,
    filter_json        jsonb,
    filter_description text,
    file_name          text,
    file_hash          text,
    file_bytes         bytea,
    export_limit       int not null default 0,
    row_count          int not null default 0,
    error_count        int not null default 0,
    truncated          boolean not null default false,
    policy_version     bigint not null default 0,
    error_message      text,
    result_json        jsonb,
    created_at         timestamptz not null,
    updated_at         timestamptz not null,
    finished_at        timestamptz,
    expires_at         timestamptz
);

create index ix_record_excel_job_actor
    on record_excel_job (tenant_id, actor_id, created_at desc);

create index ix_record_excel_job_expiry
    on record_excel_job (expires_at)
    where file_bytes is not null;
