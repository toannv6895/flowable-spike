-- Manual housekeeping wizard [docs]: named run, scope type,
-- definition filter, batch size; STOPPED status needs no DDL.
alter table housekeeping_run add column run_name varchar(255);
alter table housekeeping_run add column scope_type varchar(32);
alter table housekeeping_run add column definition_key varchar(255);
alter table housekeeping_run add column batch_size integer;
