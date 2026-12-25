-- Report designer policy (lát report-policy-20261225 trên
-- report-designer 4503e956; kiểm lại số khi hợp nhất: main đã lấy
-- V65 (workspace_app_layout) nên bản này là V66).
-- report_designer_definition: định nghĩa Báo cáo (Jasper schema
-- v1) version hoá draft -> published đóng băng bất biến +
-- content_hash SHA-256 canonical; bản published cũ chuyển
-- retired; một draft và một published duy nhất cho mỗi
-- (tenant_id, report_key). Khác record_report_definition (V54,
-- báo cáo khai báo GĐ6): hai schema khác nhau, không dùng chung
-- bảng. Nội dung ở definition_json; cột là nguồn sự thật
-- trạng thái/version/hash, server đóng dấu cả ba.
create table report_designer_definition (
    id              uuid primary key,
    tenant_id       text not null,
    report_key      text not null,
    version         int  not null check (version >= 1),
    status          text not null check (status in
                      ('draft', 'published', 'retired')),
    definition_json jsonb not null default '{}'::jsonb,
    content_hash    text not null,
    created_at      timestamptz not null,
    created_by      text not null,
    updated_at      timestamptz not null,
    updated_by      text not null,
    published_at    timestamptz,
    published_by    text,
    unique (tenant_id, report_key, version)
);

create unique index uq_report_designer_one_draft
    on report_designer_definition (tenant_id, report_key)
    where status = 'draft';

create unique index uq_report_designer_one_published
    on report_designer_definition (tenant_id, report_key)
    where status = 'published';

create index ix_report_designer_lookup
    on report_designer_definition (tenant_id, report_key, status);

-- report_designer_acl: phân quyền theo từng báo cáo, lưu server
-- (không tin khối permissions trong định nghĩa client gửi).
-- Có ACL thì hành động phải được allow tường minh cho user/group;
-- deny thắng mọi allow kể cả admin. Chưa có ACL thì quyền phẳng
-- RBAC + cổng EXPORT của nguồn dữ liệu quyết định như cũ.
create table report_designer_acl (
    tenant_id    text not null,
    report_key   text not null,
    subject_type text not null check (subject_type in
                   ('user', 'group')),
    subject_id   text not null,
    action       text not null check (action in
                   ('view', 'print', 'export', 'design',
                    'publish')),
    effect       text not null check (effect in
                   ('allow', 'deny')),
    created_at   timestamptz not null,
    created_by   text not null,
    primary key (tenant_id, report_key, subject_type,
                 subject_id, action, effect)
);

create index ix_report_designer_acl_lookup
    on report_designer_acl (tenant_id, report_key);
