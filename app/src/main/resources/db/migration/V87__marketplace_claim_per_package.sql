-- Marketplace UI Gate/Senior QA 2026-12-25: claim cài/hoàn tác theo
-- (tenant, gói, hậu tố), không theo version. Trước đây cài v2 và
-- hoàn tác về v1 giữ hai claim khác nhau và publish đè nhau; nay một
-- hàng duy nhất cho mỗi gói trong tenant, version cột là bản đang
-- chạy thật (finish chốt, gồm đích hoàn tác). Hàng trùng cũ giữ
-- hàng cập nhật gần nhất.
do $$
declare
    constraint_name text;
begin
    select conname into constraint_name
    from pg_constraint
    where conrelid = 'record_template_install'::regclass
      and contype = 'u';
    if constraint_name is not null then
        execute 'alter table record_template_install drop constraint '
            || quote_ident(constraint_name);
    end if;
end $$;

delete from record_template_install older
using record_template_install newer
where older.tenant_id = newer.tenant_id
  and older.template_key = newer.template_key
  and older.clone_suffix = newer.clone_suffix
  and (older.updated_at < newer.updated_at
       or (older.updated_at = newer.updated_at
           and older.id < newer.id));

alter table record_template_install
    add constraint uq_record_template_install_package
    unique (tenant_id, template_key, clone_suffix);
