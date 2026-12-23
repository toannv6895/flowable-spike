package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AppRolePermissionRepository extends JpaRepository<AppRolePermission,Long> { List<AppRolePermission> findByTenantIdAndRoleKey(String t,String r); List<AppRolePermission> findByTenantId(String t); void deleteByTenantIdAndRoleKey(String t,String r); }
