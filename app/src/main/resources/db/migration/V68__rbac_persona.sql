-- Persona (P1): binding user/group/role/scope/tenant + ngữ cảnh,
-- version hoá để preview/diff/test-as-user chỉ đọc.
create table if not exists rbac_persona (
    tenant_id varchar(255) not null,
    persona_key varchar(64) not null,
    version int not null,
    content_hash varchar(64) not null,
    binding_json text not null,
    created_by varchar(255),
    updated_by varchar(255),
    created_at timestamp not null,
    updated_at timestamp not null,
    primary key (tenant_id, persona_key, version)
);
