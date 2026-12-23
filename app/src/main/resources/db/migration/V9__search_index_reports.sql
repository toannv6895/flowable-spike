-- Search index + Reports read-model (2026-12-18, own-decision pending
-- Olivia's engine choice): no Quickwit/Elasticsearch/OpenSearch
-- dependency. Mutable work items (case/process/task) are indexed into
-- the app DB (H2 local, PostgreSQL AWS) behind SearchIndexPort so an
-- external engine can replace DbSearchIndexAdapter later. Content
-- items keep their existing DB query API (DOC-10) and are not indexed
-- here. Column types match the JPA entities so the postgres profile
-- validates; not yet validated on a real PostgreSQL (same debt as
-- V3-V8).
create table work_index_item (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    item_type varchar(255) not null,
    item_id varchar(255) not null,
    definition_key varchar(255),
    definition_name varchar(255),
    name varchar(2000),
    business_key varchar(255),
    business_status varchar(255),
    state varchar(255),
    status varchar(255) not null,
    assignee varchar(255),
    owner varchar(255),
    started_by varchar(255),
    parent_id varchar(255),
    scope_type varchar(255),
    candidate_users_json text,
    candidate_groups_json text,
    participants_json text,
    watchers_json text,
    policy_keys_json text,
    variables_json text,
    search_text text,
    start_time timestamp(6) with time zone,
    end_time timestamp(6) with time zone,
    due_date timestamp(6) with time zone,
    completed boolean not null default false,
    deleted boolean not null default false,
    indexed_at timestamp(6) with time zone not null,
    constraint uk_work_index_item_tenant_type_item
        unique (tenant_id, item_type, item_id)
);
create index idx_work_index_tenant_type_state
    on work_index_item (tenant_id, item_type, status);
create index idx_work_index_tenant_definition
    on work_index_item (tenant_id, definition_key);
create index idx_work_index_tenant_assignee
    on work_index_item (tenant_id, assignee);
create index idx_work_index_tenant_start
    on work_index_item (tenant_id, start_time);
create index idx_work_index_tenant_due
    on work_index_item (tenant_id, due_date);

-- Extracted variables, typed, one row per variable per item.
create table work_index_variable (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    item_type varchar(255) not null,
    item_id varchar(255) not null,
    variable_name varchar(255) not null,
    value_type varchar(255) not null,
    text_value text,
    long_value bigint,
    double_value double precision,
    boolean_value boolean,
    constraint uk_work_index_variable
        unique (tenant_id, item_type, item_id, variable_name)
);
create index idx_work_index_variable_lookup
    on work_index_variable (tenant_id, variable_name, text_value);

-- Candidate/participant/watcher relations for permission filtering.
create table work_index_participant (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    item_type varchar(255) not null,
    item_id varchar(255) not null,
    relation varchar(255) not null,
    principal varchar(255) not null,
    constraint uk_work_index_participant
        unique (tenant_id, item_type, item_id, relation, principal)
);
create index idx_work_index_participant_principal
    on work_index_participant (tenant_id, principal);

-- Variable extractor configuration per definition (own-decision shape;
-- Enterprise has a variable-extractor model type [docs]).
create table search_variable_extractor (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    item_type varchar(255) not null,
    definition_key varchar(255) not null,
    variable_names_json text not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uk_search_extractor_tenant_type_definition
        unique (tenant_id, item_type, definition_key)
);

-- Rebuild job rows (synchronous rebuild for now; status is queryable).
create table search_rebuild_job (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    status varchar(255) not null,
    case_count bigint not null default 0,
    process_count bigint not null default 0,
    task_count bigint not null default 0,
    error_message text,
    started_at timestamp(6) with time zone not null,
    finished_at timestamp(6) with time zone
);
create index idx_search_rebuild_tenant
    on search_rebuild_job (tenant_id, started_at);
