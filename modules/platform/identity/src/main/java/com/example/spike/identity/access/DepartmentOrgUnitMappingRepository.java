package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface DepartmentOrgUnitMappingRepository extends JpaRepository<DepartmentOrgUnitMapping,Long> { List<DepartmentOrgUnitMapping> findByTenantId(String t); Optional<DepartmentOrgUnitMapping> findByTenantIdAndDepartmentIgnoreCase(String t,String d); }
