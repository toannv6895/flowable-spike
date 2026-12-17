package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface BearerDenylistRepository extends JpaRepository<BearerDenylistEntry,Long> { List<BearerDenylistEntry> findByTenantId(String t); boolean existsByKindAndValueHash(String k,String h); List<BearerDenylistEntry> findByKindAndValueHash(String k,String h); }
