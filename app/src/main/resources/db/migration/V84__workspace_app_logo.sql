-- R109: logo cong ty luu backend rieng, khong nhung data URI vao
-- layout_json (varchar 100000 o V79) de shell config gon va GET logo
-- co kiem quyen thay app. logoUrl trong shell chi giu duong dan
-- runtime /api/workspace-apps/{appUrl}/logo.
alter table workspace_app_config
    add column logo_data_uri varchar(700000);
alter table workspace_app_config
    add column logo_content_type varchar(64);
