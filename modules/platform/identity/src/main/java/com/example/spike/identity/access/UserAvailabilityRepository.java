package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface UserAvailabilityRepository extends JpaRepository<UserAvailability,Long> { List<UserAvailability> findByTenantIdAndUserIdOrderByStartsAtAsc(String t,String u); List<UserAvailability> findByTenantIdOrderByStartsAtAsc(String t); }
