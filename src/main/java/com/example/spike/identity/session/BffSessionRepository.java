package com.example.spike.identity.session;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BffSessionRepository
        extends JpaRepository<BffSessionEntity, String> {
    @Modifying
    @Query("delete from BffSessionEntity e where e.expiresAt <= :now")
    int deleteExpired(@Param("now") Instant now);

    @Modifying
    @Query("delete from BffSessionEntity e "
            + "where (:sid is not null and e.sid = :sid) "
            + "or (:subject is not null and e.subject = :subject)")
    int deleteBySidOrSubject(@Param("sid") String sid,
                             @Param("subject") String subject);

    @Modifying
    @Query("delete from BffSessionEntity e where e.userId = :user "
            + "and (:tenant is null or e.tenantId = :tenant)")
    int deleteByUser(@Param("tenant") String tenant,
                     @Param("user") String user);
}
