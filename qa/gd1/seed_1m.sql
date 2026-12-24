-- QA F / E6: seed benchmark 1M bản ghi loại chính + 500k dòng con,
-- tenant lệch 90% (qa-bench 900k, 9 tenant nhỏ còn lại 100k), hạt giống
-- xác định theo generate_series (không random()). Chạy trên PostgreSQL
-- THẬT của máy benchmark/pilot, SAU khi publish định nghĩa qua API:
--   qa_bench_order: code unique indexed, branch indexed, name searchable,
--                   amount aggregatable (promoted -> prom_num_1),
--                   customer reference, lines child_collection,
--                   total computed sum(lines.amount)
--   qa_bench_line:  amount, qty
-- Slot theo registry gate2: code (unique) -> prom_text_1, amount
-- (aggregatable) -> prom_num_1, total -> prom_num_2 (seed để NULL,
-- backfill computed không có trong data). branch/status_code/
-- customer indexed TEXT auto-promotion -> prom_text_2/3/4. Seed
-- import thẳng SQL phải điền slot như đường ghi API (registry đã
-- ready từ lúc publish trên DB trống thì không backfill lại; import
-- bỏ qua slot là lỗi vận hành, đối soát slot<->JSONB bắt được).
-- name trigram.
-- Registry cấp slot khác thì sửa đúng hai cột này và ghi vào báo cáo đợt;
-- đối soát slot<->JSONB (P1.2) phải lệch 0 sau seed:
--   select count(*) from record_instance
--   where type_key='qa_bench_order'
--     and prom_num_1 is distinct from safe_numeric(data->>'amount');
-- Pilot 100k: đổi 1000000 -> 100000 và 500000 -> 50000 (một chỗ mỗi số).
-- KHÔNG chạy trên DB dùng thật. Xoá dữ liệu seed:
--   delete from record_instance where type_key like 'qa_bench_%';

insert into record_instance
  (id, tenant_id, type_key, type_version, business_key, status, data,
   source, created_at, created_by, updated_at, updated_by,
   prom_text_1, prom_num_1, prom_text_2, prom_text_3)
select
  md5('qa-bench-order-' || i)::uuid,
  case when i <= 900000 then 'qa-bench'
       else 'qa-bench-' || (i % 9) end,
  'qa_bench_order', 1, 'PO-' || i, 'OPEN',
  jsonb_build_object(
    'code', 'PO-' || i,
    'branch', (array['HN','HCM','DN','HP','CT'])[1 + i % 5],
    'name', case when i % 1000 = 0 then 'Công ty Ánh Dương ' || i
                 else 'Khách hàng ' || i end,
    'amount', ((i % 100000) / 100.0)::text,
    'status_code', case when i % 3 = 0 then 'OPEN' else 'CLOSED' end),
  'import',
  timestamptz '2026-01-01' + (i % 365) * interval '1 day',
  'qa-seed', timestamptz '2026-01-01', 'qa-seed',
  'PO-' || i,
  (i % 100000) / 100.0,
  (array['HN','HCM','DN','HP','CT'])[1 + i % 5],
  case when i % 3 = 0 then 'OPEN' else 'CLOSED' end
from generate_series(1, 1000000) as i;

insert into record_instance
  (id, tenant_id, type_key, type_version, parent_id, line_no, status, data,
   source, created_at, created_by, updated_at, updated_by)
select
  md5('qa-bench-line-' || i)::uuid,
  case when (i % 1000000) + 1 <= 900000 then 'qa-bench'
       else 'qa-bench-' || ((i % 1000000) + 1) % 9 end,
  'qa_bench_line', 1,
  md5('qa-bench-order-' || ((i % 1000000) + 1))::uuid,
  1 + i % 5, 'OPEN',
  jsonb_build_object('amount', ((i % 10000) / 100.0)::text, 'qty', '1'),
  'import', timestamptz '2026-01-01', 'qa-seed',
  timestamptz '2026-01-01', 'qa-seed'
from generate_series(1, 500000) as i;

analyze record_instance;
