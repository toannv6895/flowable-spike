package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface SamlImportedConfigRepository extends JpaRepository<SamlImportedConfig,Long> { Optional<SamlImportedConfig> findByTenantId(String t); }
