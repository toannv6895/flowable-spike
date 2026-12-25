package com.example.spike.workspaceapp.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkspaceAppConfigRepository extends JpaRepository<WorkspaceAppConfigEntity, Long> {
    Optional<WorkspaceAppConfigEntity> findByTenantIdAndAppKey(String tenantId, String appKey);

    /**
     * Khoá hàng cấu hình trong transaction ghi: kiểm expectedVersion và
     * cập nhật là một bước nguyên tử, hai lần lưu đồng thời thì lần sau
     * chờ rồi thấy version mới và bị 409 thay vì ghi đè im lặng.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from WorkspaceAppConfigEntity c "
            + "where c.tenantId = :tenantId and c.appKey = :appKey")
    Optional<WorkspaceAppConfigEntity> findByTenantIdAndAppKeyForUpdate(
            @Param("tenantId") String tenantId,
            @Param("appKey") String appKey);

    Optional<WorkspaceAppConfigEntity> findByTenantIdAndUrlSegment(String tenantId, String urlSegment);

    List<WorkspaceAppConfigEntity> findByTenantIdAndEnabledTrueOrderBySortOrderAscUrlSegmentAsc(
            String tenantId);

    void deleteByTenantIdAndAppKey(String tenantId, String appKey);
}
