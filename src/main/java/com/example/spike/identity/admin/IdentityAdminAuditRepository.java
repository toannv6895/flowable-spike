package com.example.spike.identity.admin;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
public interface IdentityAdminAuditRepository extends JpaRepository<IdentityAdminAuditEntity,Long>{
 List<IdentityAdminAuditEntity> findTop50ByTenantIdOrderByCreatedAtDesc(String tenantId);
}
