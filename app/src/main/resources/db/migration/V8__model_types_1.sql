-- Model types đợt 1: action / query / security / sequence.
-- Action + query get versioned definition tables (document/template
-- pattern: content_json keeps the observed Enterprise model shape,
-- soft delete so a removed seed is not re-seeded). Security + sequence
-- reuse their existing registries (design_security_policy /
-- design_sequence): security gains the 61-permission matrix
-- (permission_mappings_json) and the three validate-in-parent flags;
-- sequence gains max/cycle/format. Both gain a soft-delete flag so the
-- model API can delete (409 while referenced) without losing history
-- or resurrecting seeds. Compatible with H2 + PostgreSQL like V3-V7;
-- not yet validated on a real PostgreSQL (same debt as V3-V7).
create table action_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    action_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_action_definition_version
        unique (tenant_id, action_key, version)
);

create table query_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    query_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    content_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_query_definition_version
        unique (tenant_id, query_key, version)
);

alter table design_security_policy add column name varchar(255);
alter table design_security_policy
    add column permission_mappings_json text;
alter table design_security_policy
    add column validate_read_in_parent boolean not null default false;
alter table design_security_policy
    add column validate_write_in_parent boolean not null default false;
alter table design_security_policy
    add column validate_delete_in_parent boolean not null default false;
alter table design_security_policy
    add column deleted boolean not null default false;

alter table design_sequence add column max_value bigint;
alter table design_sequence
    add column cycle boolean not null default false;
alter table design_sequence add column format_prefix varchar(255);
alter table design_sequence add column format_digits integer;
alter table design_sequence
    add column deleted boolean not null default false;
