package com.example.spike.audit.infrastructure;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ErasureRedactionRepository
        extends JpaRepository<ErasureRedactionEntity, String> {

    /** Seqs redacted by executed erasures, for chain verify. */
    @Query("select r.seq from ErasureRedactionEntity r"
            + " where r.tenantId = :tenant and r.seq is not null")
    List<Long> redactedSeqs(@Param("tenant") String tenantId);
}
