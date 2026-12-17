package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface DeprovisionPolicyRepository extends JpaRepository<DeprovisionPolicy,Long> { List<DeprovisionPolicy> findByTenantId(String t); Optional<DeprovisionPolicy> findByTenantIdAndAppKey(String t,String a); }
