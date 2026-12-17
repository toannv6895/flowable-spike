package com.example.spike.identity.session;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PendingLoginRepository
        extends JpaRepository<PendingLoginEntity, String> {
    @Modifying
    @Query("delete from PendingLoginEntity e where e.expiresAt <= :now")
    int deleteExpired(@Param("now") Instant now);
}
