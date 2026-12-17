package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface StepUpPolicyRepository extends JpaRepository<StepUpPolicy,Long> { Optional<StepUpPolicy> findByTenantId(String t); }
