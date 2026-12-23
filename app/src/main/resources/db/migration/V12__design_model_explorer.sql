-- Model explorer + app overview by status [bundle tabs
-- all/main/starred/modified/lastUpdatedByMe/locked/invalid].
-- Starred/locked/updated_by live on the registry row; deploy status
-- is derived from the latest app-package manifest, invalid from
-- inline content that does not parse.
alter table design_model add column starred boolean not null default false;
alter table design_model add column locked_by varchar(255);
alter table design_model add column updated_by varchar(255);
