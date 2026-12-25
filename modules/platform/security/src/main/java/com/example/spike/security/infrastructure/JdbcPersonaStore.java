package com.example.spike.security.infrastructure;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.example.spike.security.api.PersonaModels.PersonaBinding;
import com.example.spike.security.api.PersonaModels.PersonaView;
import com.example.spike.security.application.PersonaStore;

import tools.jackson.databind.ObjectMapper;

/** JDBC store cho persona, binding lưu JSON như role definition. */
@Repository
public class JdbcPersonaStore implements PersonaStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcPersonaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private PersonaView map(java.sql.ResultSet rs, int row)
            throws java.sql.SQLException {
        PersonaBinding binding;
        try {
            binding = mapper.readValue(
                    rs.getString("binding_json"),
                    PersonaBinding.class);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "binding persona hỏng", e);
        }
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new PersonaView(rs.getString("tenant_id"),
                rs.getString("persona_key"), rs.getInt("version"),
                rs.getString("content_hash"), binding,
                rs.getString("created_by"),
                rs.getString("updated_by"),
                created == null ? null : created.toInstant(),
                updated == null ? null : updated.toInstant());
    }

    private static final String COLUMNS =
            "tenant_id, persona_key, version, content_hash, "
                    + "binding_json, created_by, updated_by, "
                    + "created_at, updated_at";

    @Override
    public List<PersonaView> listLatest(String tenantId) {
        return jdbc.query(
                "select " + COLUMNS + " from rbac_persona p "
                        + "where tenant_id = ? and version = ("
                        + "select max(version) from rbac_persona "
                        + "where tenant_id = p.tenant_id "
                        + "and persona_key = p.persona_key) "
                        + "order by persona_key",
                this::map, tenantId);
    }

    @Override
    public Optional<PersonaView> findLatest(String tenantId,
                                            String personaKey) {
        List<PersonaView> rows = jdbc.query(
                "select " + COLUMNS + " from rbac_persona "
                        + "where tenant_id = ? and persona_key = ? "
                        + "order by version desc limit 1",
                this::map, tenantId, personaKey);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<PersonaView> findVersion(String tenantId,
                                             String personaKey,
                                             int version) {
        List<PersonaView> rows = jdbc.query(
                "select " + COLUMNS + " from rbac_persona "
                        + "where tenant_id = ? and persona_key = ? "
                        + "and version = ?",
                this::map, tenantId, personaKey, version);
        return rows.stream().findFirst();
    }

    @Override
    public List<PersonaView> listVersions(String tenantId,
                                          String personaKey) {
        return jdbc.query(
                "select " + COLUMNS + " from rbac_persona "
                        + "where tenant_id = ? and persona_key = ? "
                        + "order by version",
                this::map, tenantId, personaKey);
    }

    @Override
    public int maxVersion(String tenantId, String personaKey) {
        Integer max = jdbc.queryForObject(
                "select max(version) from rbac_persona "
                        + "where tenant_id = ? and persona_key = ?",
                Integer.class, tenantId, personaKey);
        return max == null ? 0 : max;
    }

    @Override
    public void insert(PersonaView view) {
        String json;
        try {
            json = mapper.writeValueAsString(view.binding());
        } catch (Exception e) {
            throw new IllegalStateException(
                    "không ghi được binding persona", e);
        }
        jdbc.update(
                "insert into rbac_persona (" + COLUMNS + ") "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                view.tenantId(), view.personaKey(), view.version(),
                view.contentHash(), json, view.createdBy(),
                view.updatedBy(),
                Timestamp.from(view.createdAt()),
                Timestamp.from(view.updatedAt()));
    }

    @Override
    public boolean delete(String tenantId, String personaKey) {
        return jdbc.update(
                "delete from rbac_persona where tenant_id = ? "
                        + "and persona_key = ?",
                tenantId, personaKey) > 0;
    }
}
