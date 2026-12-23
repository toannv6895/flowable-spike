package com.example.spike.work.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkTaskHistoryRepository
        extends JpaRepository<WorkTaskHistoryEntity, Long> {
    List<WorkTaskHistoryEntity> findByTaskIdOrderByIdAsc(String taskId);

    List<WorkTaskHistoryEntity> findByTaskIdInOrderByIdAsc(
            Collection<String> taskIds);
}
