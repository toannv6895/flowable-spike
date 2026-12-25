package com.example.spike.security.application;

import java.util.List;
import java.util.Optional;

import com.example.spike.security.api.PersonaModels.PersonaView;

/**
 * Persistence port của persona. Mọi truy vấn kèm tenant —
 * persona tenant khác không lộ qua port này (404 như không tồn
 * tại). Mỗi lần ghi tạo version mới, version cũ giữ để diff.
 */
public interface PersonaStore {

    /** Bản mới nhất của mỗi persona trong tenant. */
    List<PersonaView> listLatest(String tenantId);

    Optional<PersonaView> findLatest(String tenantId,
                                     String personaKey);

    Optional<PersonaView> findVersion(String tenantId,
                                      String personaKey, int version);

    List<PersonaView> listVersions(String tenantId,
                                   String personaKey);

    int maxVersion(String tenantId, String personaKey);

    void insert(PersonaView view);

    /** Xoá mọi version; false khi không có persona nào. */
    boolean delete(String tenantId, String personaKey);
}
