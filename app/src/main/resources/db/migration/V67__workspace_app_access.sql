-- appAccess additive cua Workspace App (mode/subjects/scopes/rowAccess
-- dang JSON nhu access/pages/layout); null o ban ghi cu doc suy tu
-- users_access_json/groups_access_json legacy, rollback ban cu bo qua
-- cot nay va doc danh sach legacy ghi suy ra.
alter table workspace_app_config
    add column access_json varchar(100000);
