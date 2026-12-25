-- Bố cục điều hướng Workspace App (top/left/left-top/none) lưu JSON
-- cùng cách access/pages; null ở bản ghi cũ đọc về mặc định menu trái.
alter table workspace_app_config
    add column layout_json varchar(2000);
