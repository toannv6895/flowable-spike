package com.example.spike.notification.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalLinkRepository
        extends JpaRepository<ApprovalLinkEntity, Long> {

    Optional<ApprovalLinkEntity> findByTokenHash(String tokenHash);
}
