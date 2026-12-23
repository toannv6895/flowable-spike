package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface DeprovisionIncidentRepository extends JpaRepository<DeprovisionIncident,Long> { List<DeprovisionIncident> findByTenantIdOrderByIdDesc(String t); }
