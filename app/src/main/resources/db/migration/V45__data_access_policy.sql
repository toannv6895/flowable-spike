-- Core generic GĐ5 lát A: chính sách phân quyền dữ liệu
-- (docs/core-generic/gd5-design.md §5). Vòng đời draft -> publish
-- đóng băng bất biến + content_hash, bản published cũ chuyển
-- retired. Một draft và một published duy nhất cho mỗi
-- (tenant_id, policy_key); cổng đọc bản published khoá
-- 'record-data', chưa có thì fallback legacy allowedGroups.
-- Schema khớp store HTTP lát C (JdbcDataAccessPolicyStore, DDL lười
-- IF NOT EXISTS thành no-op khi migration này hạ): một bảng duy
-- nhất data_access_policy, cột grants_json. Lát A bổ sung
-- published_at/published_by (nullable, store C ghi cột tường minh
-- nên không vỡ) và partial unique một published (store C retire
-- bản cũ trước khi publish nên không xung đột).
-- Lưu ý integrator: cây nguồn hiện tới V39 (ba file V39 trùng số);
-- số V43 theo phân công lát A, renumber nếu lát khác đã lấy trước.
create table data_access_policy (
    id           uuid primary key,
    tenant_id    text not null,
    policy_key   text not null,
    version      int  not null,
    status       text not null check (status in
                   ('draft', 'published', 'retired')),
    grants_json  jsonb not null default '[]'::jsonb,
    content_hash text,
    created_at   timestamptz not null,
    created_by   text not null,
    updated_at   timestamptz not null,
    updated_by   text not null,
    published_at timestamptz,
    published_by text,
    unique (tenant_id, policy_key, version)
);

create unique index uq_data_access_policy_one_draft
    on data_access_policy (tenant_id, policy_key)
    where status = 'draft';

create unique index uq_data_access_policy_one_published
    on data_access_policy (tenant_id, policy_key)
    where status = 'published';

create index ix_data_access_policy_lookup
    on data_access_policy (tenant_id, policy_key, status);
