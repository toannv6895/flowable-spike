package com.example.spike.allocation.infrastructure;

import java.util.List;

/**
 * DDL allocation (ADR-0014) dạng idempotent dùng chung cho Flyway
 * V68 (postgres) và initializer khi Flyway tắt (dev/H2). Kiểu cột
 * chọn tương thích cả hai: varchar/numeric/timestamp/boolean.
 * Không FK chéo tenant: mọi truy vấn lọc tenant_id tường minh và
 * khoá hàng theo thứ tự chuẩn hoá trong giao dịch.
 */
public final class AllocationSchema {

    private AllocationSchema() {
    }

    public static final List<String> DDL = List.of(
            "create table if not exists allocation_pool ("
                    + "tenant_id varchar(255) not null, "
                    + "pool_key varchar(128) not null, "
                    + "label varchar(255), unit varchar(64), "
                    + "capacity numeric(38,10) not null "
                    + "check (capacity >= 0), "
                    + "held numeric(38,10) not null default 0 "
                    + "check (held >= 0), "
                    + "consumed numeric(38,10) not null default 0 "
                    + "check (consumed >= 0), "
                    + "allow_partial boolean not null default true, "
                    + "waitlist_enabled boolean not null default true, "
                    + "status varchar(16) not null default 'ACTIVE', "
                    + "version bigint not null default 1, "
                    + "created_by varchar(255) not null, "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null, "
                    + "primary key (tenant_id, pool_key), "
                    + "check (held + consumed <= capacity))",
            "create table if not exists allocation_reservation ("
                    + "id varchar(36) primary key, "
                    + "tenant_id varchar(255) not null, "
                    + "pool_key varchar(128) not null, "
                    + "demand_type_key varchar(128), "
                    + "demand_record_id varchar(36), "
                    + "demand_ref varchar(512), "
                    + "requested numeric(38,10) not null "
                    + "check (requested > 0), "
                    + "held numeric(38,10) not null default 0 "
                    + "check (held >= 0), "
                    + "consumed numeric(38,10) not null default 0 "
                    + "check (consumed >= 0), "
                    + "released numeric(38,10) not null default 0 "
                    + "check (released >= 0), "
                    + "status varchar(16) not null, "
                    + "priority int not null default 0, "
                    + "expires_at timestamp, "
                    + "owner_id varchar(255) not null, "
                    + "owner_group varchar(255), "
                    + "version bigint not null default 1, "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null)",
            "create index if not exists ix_alloc_res_pool "
                    + "on allocation_reservation "
                    + "(tenant_id, pool_key, status, priority, created_at)",
            "create index if not exists ix_alloc_res_expiry "
                    + "on allocation_reservation "
                    + "(tenant_id, status, expires_at)",
            "create table if not exists allocation_match_document ("
                    + "tenant_id varchar(255) not null, "
                    + "doc_key varchar(128) not null, "
                    + "type_key varchar(128), record_id varchar(36), "
                    + "ref varchar(512), side varchar(64) not null, "
                    + "group_key varchar(128), "
                    + "total numeric(38,10) not null check (total > 0), "
                    + "matched numeric(38,10) not null default 0 "
                    + "check (matched >= 0 and matched <= total), "
                    + "owner_id varchar(255) not null, "
                    + "owner_group varchar(255), "
                    + "version bigint not null default 1, "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null, "
                    + "primary key (tenant_id, doc_key))",
            "create index if not exists ix_alloc_match_doc_group "
                    + "on allocation_match_document "
                    + "(tenant_id, group_key, side)",
            "create table if not exists allocation_match_link ("
                    + "id varchar(36) primary key, "
                    + "tenant_id varchar(255) not null, "
                    + "group_key varchar(128), "
                    + "left_doc_key varchar(128) not null, "
                    + "right_doc_key varchar(128) not null, "
                    + "amount numeric(38,10) not null "
                    + "check (amount > 0), "
                    + "status varchar(16) not null default 'ACTIVE', "
                    + "reason varchar(512), "
                    + "created_by varchar(255) not null, "
                    + "created_at timestamp not null, "
                    + "reversed_at timestamp, reversed_by varchar(255))",
            "create index if not exists ix_alloc_match_link_group "
                    + "on allocation_match_link (tenant_id, group_key, "
                    + "status)",
            "create table if not exists allocation_event ("
                    + "seq bigint generated by default as identity "
                    + "primary key, "
                    + "tenant_id varchar(255) not null, "
                    + "entity_kind varchar(32) not null, "
                    + "entity_id varchar(128) not null, "
                    + "action varchar(32) not null, "
                    + "amount numeric(38,10), "
                    + "from_ref varchar(512), to_ref varchar(512), "
                    + "actor_id varchar(255) not null, "
                    + "reason varchar(512), "
                    + "created_at timestamp not null)",
            "create index if not exists ix_alloc_event_entity "
                    + "on allocation_event (tenant_id, entity_id, seq)",
            "create table if not exists allocation_idempotency ("
                    + "tenant_id varchar(255) not null, "
                    + "operation varchar(64) not null, "
                    + "idem_key varchar(255) not null, "
                    + "request_hash varchar(64) not null, "
                    + "result_id varchar(128) not null, "
                    + "created_at timestamp not null, "
                    + "primary key (tenant_id, operation, idem_key))",
            // Lát dọc 1 (V74): cột bổ sung cho DB đã tạo trước đó;
            // create-table ở trên giữ nguyên cho DB mới + alter này
            // idempotent trên cả PostgreSQL và H2.
            "alter table allocation_pool add column if not exists"
                    + " sort_at timestamp",
            "alter table allocation_reservation add column"
                    + " if not exists batch_id varchar(36)",
            "create index if not exists ix_alloc_res_batch"
                    + " on allocation_reservation (tenant_id, batch_id)",
            "alter table allocation_match_document add column"
                    + " if not exists quantity numeric(38,10)",
            "alter table allocation_match_document add column"
                    + " if not exists unit_price numeric(38,10)");
}
