package com.example.spike.dataobject.application;

import java.time.Instant;
import java.util.UUID;

import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.LegacyIdCounterEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyIdCounterRepository;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaRepository;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapEntity;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cấp id cũ cho bản ghi phía record chưa có ánh xạ (sinh qua API
 * mới, hoặc tạo qua API cũ sau cắt chuyển) và ghi ánh xạ + siêu dữ
 * liệu trong cùng giao dịch sổ sách. Id cấp ra không bao giờ trùng
 * id bảng cũ: mỗi lần cấp đều nâng bộ đếm trên max(do_instance.id)
 * và id cũ đã ánh xạ (bảng cũ còn nhận ghi sau khi V33 gieo đếm).
 */
@Service
public class LegacyIdAllocator {

    private final LegacyIdCounterRepository counterRepository;
    private final MigrationMapRepository mapRepository;
    private final LegacyInstanceMetaRepository metaRepository;
    private final DataObjectInstanceRepository instanceRepository;

    public LegacyIdAllocator(LegacyIdCounterRepository counterRepository,
                             MigrationMapRepository mapRepository,
                             LegacyInstanceMetaRepository metaRepository,
                             DataObjectInstanceRepository instanceRepository) {
        this.counterRepository = counterRepository;
        this.mapRepository = mapRepository;
        this.metaRepository = metaRepository;
        this.instanceRepository = instanceRepository;
    }

    @Transactional
    public synchronized long allocate(String tenantId, String definitionKey,
                                      UUID newId, long versionOffset,
                                      Instant createdAt, String createdBy) {
        return mapRepository.findByNewId(tenantId, definitionKey, newId)
                .map(MigrationMapEntity::legacyId)
                .orElseGet(() -> {
                    LegacyIdCounterEntity counter = counterRepository
                            .findForUpdate(1L)
                            .orElseGet(() -> counterRepository.save(
                                    new LegacyIdCounterEntity(
                                            instanceRepository.maxId() + 1)));
                    // Bảng cũ vẫn nhận ghi trước cắt chuyển sau khi V33
                    // gieo bộ đếm, nên mốc an toàn phải tính lại mỗi lần
                    // cấp: trên cả max(do_instance.id) lẫn id đã ánh xạ.
                    counter.ensureAbove(Math.max(
                            instanceRepository.maxId(),
                            mapRepository.maxLegacyId()));
                    long legacyId = counter.allocate();
                    counterRepository.save(counter);
                    mapRepository.save(new MigrationMapEntity(
                            tenantId, definitionKey, legacyId, newId));
                    metaRepository.save(new LegacyInstanceMetaEntity(
                            tenantId, definitionKey, legacyId, versionOffset,
                            createdAt, createdBy));
                    return legacyId;
                });
    }
}
