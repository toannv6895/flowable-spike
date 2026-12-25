-- Graph du lieu generic versioned/explosion (ADR-0013, module
-- datagraph). Version theo node cha, published bat bien, effective
-- range khong chong lan (ep o service khi publish). Attributes va
-- snapshot payload luu text JSON de SQL chay ca H2/PostgreSQL.
create table data_graph (
    tenant_id varchar(128) not null,
    graph_key varchar(128) not null,
    name varchar(512) not null,
    relation_type varchar(128) not null,
    node_type varchar(128),
    acyclic boolean not null default true,
    created_at timestamp not null,
    created_by varchar(256),
    primary key (tenant_id, graph_key)
);

create table data_graph_node (
    tenant_id varchar(128) not null,
    graph_key varchar(128) not null,
    node_key varchar(128) not null,
    label varchar(512) not null,
    node_type varchar(128),
    sensitivity varchar(32) not null default 'NORMAL',
    attributes_json varchar(8192) not null default '{}',
    primary key (tenant_id, graph_key, node_key)
);

create table data_graph_version (
    id varchar(64) not null primary key,
    tenant_id varchar(128) not null,
    graph_key varchar(128) not null,
    parent_node_key varchar(128) not null,
    version_no int not null,
    status varchar(32) not null,
    effective_from date not null,
    effective_to date,
    content_hash varchar(128) not null,
    created_by varchar(256),
    created_at timestamp not null,
    published_at timestamp,
    unique (tenant_id, graph_key, parent_node_key, version_no)
);

create index idx_data_graph_version_lookup
    on data_graph_version (tenant_id, graph_key, parent_node_key, status);

create table data_graph_edge (
    version_id varchar(64) not null,
    tenant_id varchar(128) not null,
    graph_key varchar(128) not null,
    parent_node_key varchar(128) not null,
    child_node_key varchar(128) not null,
    quantity numeric(38, 12) not null,
    factor numeric(38, 12) not null default 1,
    sort_order int not null default 0,
    edge_type varchar(128) not null default '',
    unit varchar(32),
    unit_factor numeric(38, 12) not null default 1,
    loss_percent numeric(38, 12) not null default 0,
    primary key (version_id, child_node_key, edge_type)
);

create index idx_data_graph_edge_child
    on data_graph_edge (tenant_id, graph_key, child_node_key);

create table data_graph_snapshot (
    id varchar(64) not null primary key,
    tenant_id varchar(128) not null,
    graph_key varchar(128) not null,
    root_node_key varchar(128) not null,
    as_of date not null,
    root_quantity numeric(38, 12) not null,
    consumer_ref varchar(512),
    payload_json varchar(1048576) not null,
    content_hash varchar(128) not null,
    created_by varchar(256),
    created_at timestamp not null
);
