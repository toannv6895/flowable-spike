-- Shell kéo-thả + placeholder binding làm layout_json vượt 2000 ký tự
-- (shell thật vài chục node đã >2000); nới bằng pages_json/access_json.
alter table workspace_app_config
    alter column layout_json type varchar(100000);
