-- Core generic GĐ6 đội B: báo cáo + mẫu in (gd6-design §3.4, §1.3
-- phân bổ V48). Vòng đời draft -> publish đóng băng bất biến +
-- content_hash, bản published cũ chuyển retired; một draft và một
-- published duy nhất cho mỗi (tenant_id, key). Nội dung định nghĩa
-- nằm ở definition_json; cột là nguồn sự thật trạng thái/version.
create table record_report_definition (
    id              uuid primary key,
    tenant_id       text not null,
    report_key      text not null,
    version         int  not null,
    status          text not null check (status in
                      ('draft', 'published', 'retired')),
    definition_json jsonb not null default '{}'::jsonb,
    content_hash    text,
    created_at      timestamptz not null,
    created_by      text not null,
    updated_at      timestamptz not null,
    updated_by      text not null,
    published_at    timestamptz,
    published_by    text,
    unique (tenant_id, report_key, version)
);

create unique index uq_record_report_one_draft
    on record_report_definition (tenant_id, report_key)
    where status = 'draft';

create unique index uq_record_report_one_published
    on record_report_definition (tenant_id, report_key)
    where status = 'published';

create index ix_record_report_lookup
    on record_report_definition (tenant_id, report_key, status);

create table record_print_template (
    id              uuid primary key,
    tenant_id       text not null,
    template_key    text not null,
    version         int  not null,
    status          text not null check (status in
                      ('draft', 'published', 'retired')),
    definition_json jsonb not null default '{}'::jsonb,
    content_hash    text,
    created_at      timestamptz not null,
    created_by      text not null,
    updated_at      timestamptz not null,
    updated_by      text not null,
    published_at    timestamptz,
    published_by    text,
    unique (tenant_id, template_key, version)
);

create unique index uq_record_print_one_draft
    on record_print_template (tenant_id, template_key)
    where status = 'draft';

create unique index uq_record_print_one_published
    on record_print_template (tenant_id, template_key)
    where status = 'published';

create index ix_record_print_lookup
    on record_print_template (tenant_id, template_key, status);
