-- Search rebuild safety (Hub/Inspect-2, cluster B, adversarial S1/S2):
-- no generation/staging. The three index tables carry unique keys
-- (tenant,type,item[,variable|relation+principal]) from V9, so a
-- second generation cannot coexist in the same tables without a
-- schema rewrite of every read path; the safe slice instead is
-- upsert-first / delete-stale-after by seen-ids on the serving
-- tables, a DB claim so two nodes cannot rebuild one tenant at
-- once, heartbeat + stale reclaim for a killed rebuild, and a
-- dirty table so live refreshes during a rebuild are replayed
-- before the job completes.
--
-- claim_key is the tenant id exactly while a job (full rebuild,
-- extractor reindex or purge) holds the tenant index, and null
-- once it finishes/fails; the unique index then admits at most
-- one claim holder per tenant (same portable pattern as
-- uq_sla_ml_override_pending in V28, PostgreSQL + H2).

alter table search_rebuild_job
    add column kind varchar(255) not null default 'full';
alter table search_rebuild_job add column phase varchar(255);
alter table search_rebuild_job
    add column heartbeat_at timestamp(6) with time zone;
alter table search_rebuild_job add column claim_key varchar(255);
alter table search_rebuild_job add column scope_type varchar(255);
alter table search_rebuild_job
    add column scope_definition_key varchar(255);
alter table search_rebuild_job
    add column purged_count bigint not null default 0;

-- A job still marked running at deploy time belonged to the old
-- synchronous rebuild in a process that no longer exists; close it
-- as failed instead of letting it block the tenant forever. The
-- index rows it had already upserted stay (upsert-first), so the
-- serving index is never emptied by this.
update search_rebuild_job
   set status = 'failed',
       error_message = coalesce(error_message,
           'reclaimed by V30: rebuild did not finish before deploy'),
       finished_at = coalesce(finished_at, started_at),
       heartbeat_at = coalesce(heartbeat_at, started_at)
 where status = 'running';

create unique index uq_search_rebuild_claim
    on search_rebuild_job (claim_key);
create index idx_search_rebuild_tenant_status
    on search_rebuild_job (tenant_id, status, started_at);

-- Live refreshes that land while a claim holder is rebuilding the
-- tenant: replayed from the engine before the job completes, so a
-- rebuild snapshot can never resurrect a deleted item or overwrite
-- a newer refresh. Rows left by a killed rebuild are replayed by
-- the next purge/rebuild drain.
create table search_index_dirty (
    tenant_id varchar(255) not null,
    item_type varchar(255) not null,
    item_id varchar(255) not null,
    hint_status varchar(255),
    changed_at timestamp(6) with time zone not null,
    constraint pk_search_index_dirty
        primary key (tenant_id, item_type, item_id)
);
create index idx_search_index_dirty_tenant
    on search_index_dirty (tenant_id, changed_at);
