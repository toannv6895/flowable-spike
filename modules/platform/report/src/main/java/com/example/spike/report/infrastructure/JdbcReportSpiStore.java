package com.example.spike.report.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import com.example.spike.report.application.ReportSpiRegistry;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** JDBC SPI registry store (Flyway V82, postgres profile). */
@Repository
@Profile("postgres")
public class JdbcReportSpiStore implements ReportSpiRegistry.Store {

    private static final String COLUMNS = "descriptor_key, kind, "
            + "version, status, tenant_scope, binding, label, "
            + "properties_schema, signature, approved_by, created_by";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcReportSpiStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ReportSpiRegistry.Descriptor> listAll() {
        return jdbc.query("select " + COLUMNS
                + " from report_spi_registry"
                + " order by descriptor_key, version", rowMapper());
    }

    @Override
    public Optional<ReportSpiRegistry.Descriptor> find(
            String key, int version) {
        List<ReportSpiRegistry.Descriptor> rows = jdbc.query(
                "select " + COLUMNS + " from report_spi_registry"
                        + " where descriptor_key = ? and version = ?",
                rowMapper(), key, version);
        return rows.stream().findFirst();
    }

    @Override
    public void upsert(ReportSpiRegistry.Descriptor descriptor,
                       Instant now) {
        jdbc.update("insert into report_spi_registry ("
                        + COLUMNS + ", created_at, updated_at)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                        + " ?, ?)"
                        + " on conflict (descriptor_key, version,"
                        + " tenant_scope) do update set"
                        + " kind = excluded.kind,"
                        + " status = excluded.status,"
                        + " binding = excluded.binding,"
                        + " label = excluded.label,"
                        + " properties_schema ="
                        + " excluded.properties_schema,"
                        + " signature = excluded.signature,"
                        + " approved_by = excluded.approved_by,"
                        + " updated_at = excluded.updated_at",
                descriptor.key(), descriptor.kind().name(),
                descriptor.version(), descriptor.status().name(),
                descriptor.tenantScope(), descriptor.binding(),
                descriptor.label(),
                jsonParam(descriptor.propertiesSchema()),
                descriptor.signature(), descriptor.approvedBy(),
                descriptor.createdBy(), Timestamp.from(now),
                Timestamp.from(now));
    }

    private SqlParameterValue jsonParam(Object value) {
        try {
            return new SqlParameterValue(java.sql.Types.OTHER,
                    mapper.writeValueAsString(
                            value == null ? Map.of() : value));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private RowMapper<ReportSpiRegistry.Descriptor> rowMapper() {
        return (rs, rowNum) -> {
            Map<String, Object> schema;
            try {
                String json = rs.getString("properties_schema");
                schema = json == null || json.isBlank() ? Map.of()
                        : mapper.readValue(json,
                                new TypeReference<
                                        Map<String, Object>>() {
                                });
            } catch (Exception e) {
                schema = Map.of();
            }
            return new ReportSpiRegistry.Descriptor(
                    rs.getString("descriptor_key"),
                    ReportSpiRegistry.Kind.valueOf(
                            rs.getString("kind")),
                    rs.getInt("version"),
                    ReportSpiRegistry.Status.valueOf(
                            rs.getString("status")),
                    rs.getString("tenant_scope"),
                    rs.getString("binding"),
                    rs.getString("label"), schema,
                    rs.getString("signature"),
                    rs.getString("approved_by"),
                    rs.getString("created_by"));
        };
    }
}
