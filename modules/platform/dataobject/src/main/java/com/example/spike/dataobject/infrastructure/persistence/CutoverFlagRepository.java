package com.example.spike.dataobject.infrastructure.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CutoverFlagRepository
        extends JpaRepository<CutoverFlagEntity, CutoverFlagEntity.Id> {

    @Query("select f from CutoverFlagEntity f where f.id.tenantId = :tenantId "
            + "and f.id.definitionKey = :definitionKey")
    Optional<CutoverFlagEntity> findFlag(@Param("tenantId") String tenantId,
                                         @Param("definitionKey") String definitionKey);

    /** Khoá hàng cờ khi lật trạng thái: hai lần cắt chuyển đua nhau
     *  thì một thắng, một thấy trạng thái mới và bị chặn tường minh. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from CutoverFlagEntity f where f.id.tenantId = :tenantId "
            + "and f.id.definitionKey = :definitionKey")
    Optional<CutoverFlagEntity> findFlagForUpdate(@Param("tenantId") String tenantId,
                                                  @Param("definitionKey") String definitionKey);
}
