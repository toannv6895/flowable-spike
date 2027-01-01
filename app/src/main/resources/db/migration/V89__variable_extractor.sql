-- Variable extractor model (PLAN-20261227 B1, D1/D4/D6): versioned
-- definition table mirroring action_definition (V8) — content_json
-- keeps the documented shape verbatim, soft delete keeps version
-- history for scrub bookkeeping. Column names mirror
-- VariableExtractorDefinitionEntity (extractor_key, not model_key).
-- The dev/H2 profile runs Flyway off with Hibernate owning DDL, so
-- this file only has to be PostgreSQL-correct; entity annotations
-- carry the same constraints for H2.
create table variable_extractor_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    extractor_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_variable_extractor_definition_version
        unique (tenant_id, extractor_key, version)
);
create index idx_variable_extractor_definition_tenant
    on variable_extractor_definition (tenant_id, extractor_key, version);

-- Custom fields + virtual variables share the typed EAV table (D4,
-- no jsonb): a legacy/variable row keeps field_name = '' and
-- variable_name = the variable; a custom-field row is told apart
-- by field_name = the declared field (row shape is the B6 adapter
-- contract). analyzer/extractor_key/extractor_version record
-- provenance so deploy/delete can scrub exactly one definition's
-- targets (D8). date_value completes the typed columns.
alter table work_index_variable
    add column field_name varchar(255) not null default '';
alter table work_index_variable
    add column date_value timestamp(6) with time zone;
alter table work_index_variable
    add column analyzer varchar(255);
alter table work_index_variable
    add column extractor_key varchar(255);
alter table work_index_variable
    add column extractor_version integer;

-- One row per variable AND per custom field of an item.
alter table work_index_variable
    drop constraint if exists uk_work_index_variable;
alter table work_index_variable
    drop constraint if exists uq_work_index_variable;
alter table work_index_variable
    add constraint uk_work_index_variable
        unique (tenant_id, item_type, item_id, variable_name, field_name);

-- Typed lookup/range indexes for custom fields (query pushdown
-- later; scrub and where-used already filter on these). QA D8:
-- text_value is unbounded text, so a plain btree on it fails on
-- rows over ~2704 bytes; the text index is partial over short
-- values (keyword fields are capped at 1024 chars by the engine,
-- longer text stays findable via the trigram index below).
create index idx_work_index_variable_field_text
    on work_index_variable (tenant_id, field_name, text_value)
    where length(text_value) <= 512;
create index idx_work_index_variable_field_long
    on work_index_variable (tenant_id, field_name, long_value);
create index idx_work_index_variable_field_double
    on work_index_variable (tenant_id, field_name, double_value);
create index idx_work_index_variable_field_date
    on work_index_variable (tenant_id, field_name, date_value);
create index idx_work_index_variable_extractor
    on work_index_variable (tenant_id, extractor_key);

-- Trigram substring search over extracted text (D6). Guarded like
-- V32: an environment without extension privilege must not block
-- the migration; substring search stays correct via the in-memory
-- query path, only slower.
do $$
begin
    create extension if not exists pg_trgm;
    create index if not exists idx_work_index_variable_text_trgm
        on work_index_variable using gin (text_value gin_trgm_ops);
exception when insufficient_privilege or feature_not_supported
        or undefined_object then
    raise notice 'pg_trgm unavailable: variable text trigram index skipped';
end $$;
