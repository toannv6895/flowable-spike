package com.example.spike.identity.admin;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface IdentityProviderConfigRepository extends JpaRepository<IdentityProviderConfigEntity,Long>{
 Optional<IdentityProviderConfigEntity> findByTenantId(String tenantId);
}
