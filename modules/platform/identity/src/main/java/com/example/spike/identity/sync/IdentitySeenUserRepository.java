package com.example.spike.identity.sync;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentitySeenUserRepository
        extends JpaRepository<IdentitySeenUser, Long> {
    Optional<IdentitySeenUser> findByTenantIdAndUserId(
            String tenantId, String userId);

    java.util.List<IdentitySeenUser> findByTenantIdOrderByUserIdAsc(
            String tenantId);
}
