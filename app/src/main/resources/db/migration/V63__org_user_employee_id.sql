-- HR fix A 2026-12-24: mã nhân viên overlay trên hồ sơ org,
-- nguồn subjectAttr.employeeId cho data policy tự phục vụ.
-- Duy nhất theo tenant khi có giá trị (hai tài khoản cùng mã là
-- mạo danh trong predicate hàng).
alter table org_user_profile add column employee_id varchar(128);
create unique index uq_org_user_employee_id
    on org_user_profile (tenant_id, employee_id)
    where employee_id is not null;
