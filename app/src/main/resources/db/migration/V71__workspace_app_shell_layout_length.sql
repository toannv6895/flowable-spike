-- layout.shell (Application designer keo-tha) nam trong layout_json:
-- shell thuc te (header + cay menu) vuot xa varchar(2000) cua V65, moi
-- lan luu deu loi du lieu va bi che thanh 409 trung URL. Noi cot bang
-- pages_json (200 node dieu huong toi da can ~100k ky tu).
alter table workspace_app_config
    alter column layout_json type varchar(200000);
