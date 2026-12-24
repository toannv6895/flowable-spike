-- Core generic GĐ1 gate2 (E6): hình dạng chỉ mục record_instance.
--
-- V32 tạo 12 chỉ mục slot nền toàn bảng (tenant, type, slot ASC):
-- không khớp ngữ nghĩa sắp xếp NULLS LAST cả hai chiều, không có id
-- tie-break, và mọi loại phải trả chi phí ghi cho slot không dùng.
-- Từ gate2 registry sở hữu chỉ mục theo trường thật sự promoted:
-- (tenant, type, slot ASC|DESC NULLS LAST, id) INCLUDE slot số còn
-- lại; chỉ mục biểu thức thành (tenant, type, (expr), id) INCLUDE
-- slot số (nâng cấp v2 do worker registry thực hiện, không làm
-- trong migration vì CREATE INDEX CONCURRENTLY ngoài giao dịch).
-- Cửa sổ giữa migration này và vòng worker đầu tiên: truy vấn slot
-- vẫn đúng kết quả, chỉ chậm hơn; worker poll mặc định 60s.
drop index if exists ix_record_instance_prom_text_1;
drop index if exists ix_record_instance_prom_text_2;
drop index if exists ix_record_instance_prom_text_3;
drop index if exists ix_record_instance_prom_text_4;
drop index if exists ix_record_instance_prom_num_1;
drop index if exists ix_record_instance_prom_num_2;
drop index if exists ix_record_instance_prom_num_3;
drop index if exists ix_record_instance_prom_num_4;
drop index if exists ix_record_instance_prom_ts_1;
drop index if exists ix_record_instance_prom_ts_2;
drop index if exists ix_record_instance_prom_bool_1;
drop index if exists ix_record_instance_prom_bool_2;

-- Dòng con: khớp ORDER BY line_no NULLS LAST, id của đường đọc cha
-- (trước đây thiếu id nên planner phải sort lại tập con).
drop index if exists ix_record_instance_children;
create index ix_record_instance_children
    on record_instance (tenant_id, type_key, parent_id,
                        line_no nulls last, id)
    where parent_id is not null and deleted_at is null;
