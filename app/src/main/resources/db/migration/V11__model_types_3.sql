-- Model types đợt 3: user / businessApi / test.
-- Versioned definition tables (document/template pattern: content_json
-- keeps the model shape verbatim, unknown fields round-trip, soft
-- delete so a removed seed is not re-seeded). user/businessApi are
-- observed demo Design model types (2026-12-19); test is the local
-- test-set model (demo stores test sets per model, not a model type).
create table user_model_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    model_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_user_model_version
        unique (tenant_id, model_key, version)
);

create table business_api_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    model_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_business_api_version
        unique (tenant_id, model_key, version)
);

create table test_model_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    model_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_test_model_version
        unique (tenant_id, model_key, version)
);
