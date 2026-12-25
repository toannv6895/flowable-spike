package com.example.spike.datagraph.infrastructure;

import java.sql.Date;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.example.spike.datagraph.api.DataGraphModels.ExplosionResult;
import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphEdge;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.api.DataGraphModels.Sensitivity;
import com.example.spike.datagraph.api.DataGraphModels.VersionStatus;
import com.example.spike.datagraph.application.DataGraphRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC thuần trên bảng {@code data_graph_*} (Flyway V68, profile
 * postgres). SQL không dùng cú pháp riêng PostgreSQL (không JSONB
 * cast) để test H2 chạy cùng câu lệnh.
 */
@Repository
@Profile("postgres")
public class JdbcDataGraphRepository implements DataGraphRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcDataGraphRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertGraph(GraphDef def) {
        jdbc.update("insert into data_graph (tenant_id, graph_key, "
                + "name, relation_type, node_type, acyclic, "
                + "created_at, created_by) values (?,?,?,?,?,?,?,?)",
                def.tenantId(), def.key(), def.name(),
                def.relationType(), def.nodeType(), def.acyclic(),
                Timestamp.from(def.createdAt()), def.createdBy());
    }

    @Override
    public Optional<GraphDef> findGraph(String tenantId,
                                        String graphKey) {
        List<GraphDef> rows = jdbc.query(
                "select * from data_graph where tenant_id = ? "
                        + "and graph_key = ?",
                (rs, i) -> new GraphDef(rs.getString("tenant_id"),
                        rs.getString("graph_key"),
                        rs.getString("name"),
                        rs.getString("relation_type"),
                        rs.getString("node_type"),
                        rs.getBoolean("acyclic"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("created_by")),
                tenantId, graphKey);
        return rows.stream().findFirst();
    }

    @Override
    public List<GraphDef> listGraphs(String tenantId) {
        return jdbc.query("select * from data_graph "
                + "where tenant_id = ? order by graph_key",
                (rs, i) -> new GraphDef(rs.getString("tenant_id"),
                        rs.getString("graph_key"),
                        rs.getString("name"),
                        rs.getString("relation_type"),
                        rs.getString("node_type"),
                        rs.getBoolean("acyclic"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("created_by")),
                tenantId);
    }

    @Override
    public void upsertNode(String tenantId, GraphNode node) {
        String json = writeJson(node.attributes());
        int updated = jdbc.update("update data_graph_node set "
                + "label = ?, node_type = ?, sensitivity = ?, "
                + "attributes_json = ? where tenant_id = ? "
                + "and graph_key = ? and node_key = ?",
                node.label(), node.nodeType(),
                node.sensitivity().name(), json, tenantId,
                node.graphKey(), node.nodeKey());
        if (updated == 0) {
            jdbc.update("insert into data_graph_node (tenant_id, "
                    + "graph_key, node_key, label, node_type, "
                    + "sensitivity, attributes_json) "
                    + "values (?,?,?,?,?,?,?)",
                    tenantId, node.graphKey(), node.nodeKey(),
                    node.label(), node.nodeType(),
                    node.sensitivity().name(), json);
        }
    }

    @Override
    public List<GraphNode> listNodes(String tenantId, String graphKey) {
        return jdbc.query("select * from data_graph_node "
                + "where tenant_id = ? and graph_key = ? "
                + "order by node_key",
                (rs, i) -> new GraphNode(rs.getString("graph_key"),
                        rs.getString("node_key"),
                        rs.getString("label"),
                        rs.getString("node_type"),
                        Sensitivity.valueOf(
                                rs.getString("sensitivity")),
                        readAttributes(
                                rs.getString("attributes_json")),
                        false),
                tenantId, graphKey);
    }

    @Override
    public void insertVersion(String tenantId, GraphVersion version) {
        jdbc.update("insert into data_graph_version (id, tenant_id, "
                + "graph_key, parent_node_key, version_no, status, "
                + "effective_from, effective_to, content_hash, "
                + "created_by, created_at, published_at) "
                + "values (?,?,?,?,?,?,?,?,?,?,?,?)",
                version.id(), tenantId, version.graphKey(),
                version.parentNodeKey(), version.versionNo(),
                version.status().name(),
                Date.valueOf(version.effectiveFrom()),
                version.effectiveTo() == null ? null
                        : Date.valueOf(version.effectiveTo()),
                version.contentHash(), version.createdBy(),
                Timestamp.from(version.createdAt()),
                version.publishedAt() == null ? null
                        : Timestamp.from(version.publishedAt()));
        for (GraphEdge edge : version.edges()) {
            jdbc.update("insert into data_graph_edge (version_id, "
                    + "tenant_id, graph_key, parent_node_key, "
                    + "child_node_key, quantity, factor, sort_order, "
                    + "edge_type, unit, unit_factor, loss_percent) "
                    + "values (?,?,?,?,?,?,?,?,?,?,?,?)",
                    version.id(), tenantId, version.graphKey(),
                    edge.parentNodeKey(), edge.childNodeKey(),
                    edge.quantity(), edge.factor(),
                    edge.sortOrderOrDefault(),
                    edge.edgeTypeOrDefault(), edge.unit(),
                    edge.unitFactorOrDefault(),
                    edge.lossPercentOrDefault());
        }
    }

    @Override
    public void updateVersionStatus(String tenantId,
                                    GraphVersion version) {
        jdbc.update("update data_graph_version set status = ?, "
                + "published_at = ? where tenant_id = ? and id = ?",
                version.status().name(),
                version.publishedAt() == null ? null
                        : Timestamp.from(version.publishedAt()),
                tenantId, version.id());
    }

    @Override
    public List<GraphVersion> listVersions(String tenantId,
                                           String graphKey) {
        Map<String, List<GraphEdge>> edgesByVersion =
                new LinkedHashMap<>();
        jdbc.query("select * from data_graph_edge where tenant_id = ? "
                + "and graph_key = ? order by sort_order, "
                + "child_node_key",
                (rs, i) -> {
                    String edgeType = rs.getString("edge_type");
                    GraphEdge edge = new GraphEdge(
                            rs.getString("parent_node_key"),
                            rs.getString("child_node_key"),
                            rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("factor"),
                            rs.getInt("sort_order"),
                            edgeType == null || edgeType.isBlank()
                                    ? null : edgeType,
                            rs.getString("unit"),
                            rs.getBigDecimal("unit_factor"),
                            rs.getBigDecimal("loss_percent"));
                    edgesByVersion.computeIfAbsent(
                            rs.getString("version_id"),
                            k -> new ArrayList<>()).add(edge);
                    return edge;
                }, tenantId, graphKey);
        return jdbc.query("select * from data_graph_version "
                + "where tenant_id = ? and graph_key = ? "
                + "order by parent_node_key, version_no",
                (rs, i) -> toVersion(rs, edgesByVersion),
                tenantId, graphKey);
    }

    @Override
    public Optional<GraphVersion> findVersion(String tenantId,
                                              String graphKey,
                                              String versionId) {
        return listVersions(tenantId, graphKey).stream()
                .filter(v -> v.id().equals(versionId)).findFirst();
    }

    @Override
    public void insertSnapshot(String tenantId,
                               GraphSnapshot snapshot,
                               String payloadJson) {
        jdbc.update("insert into data_graph_snapshot (id, tenant_id, "
                + "graph_key, root_node_key, as_of, root_quantity, "
                + "consumer_ref, payload_json, content_hash, "
                + "created_by, created_at) "
                + "values (?,?,?,?,?,?,?,?,?,?,?)",
                snapshot.id(), tenantId, snapshot.graphKey(),
                snapshot.rootNodeKey(),
                Date.valueOf(snapshot.asOf()),
                snapshot.rootQuantity(), snapshot.consumerRef(),
                payloadJson, snapshot.contentHash(),
                snapshot.createdBy(),
                Timestamp.from(snapshot.createdAt()));
    }

    @Override
    public Optional<StoredSnapshot> findSnapshot(String tenantId,
                                                 String graphKey,
                                                 String snapshotId) {
        List<StoredSnapshot> rows = jdbc.query(
                "select * from data_graph_snapshot "
                        + "where tenant_id = ? and graph_key = ? "
                        + "and id = ?",
                (rs, i) -> {
                    String payload = rs.getString("payload_json");
                    ExplosionResult explosion;
                    try {
                        explosion = objectMapper.readValue(payload,
                                ExplosionResult.class);
                    } catch (Exception e) {
                        throw new IllegalStateException(
                                "Snapshot payload hỏng", e);
                    }
                    GraphSnapshot snapshot = new GraphSnapshot(
                            rs.getString("id"),
                            rs.getString("graph_key"),
                            rs.getString("root_node_key"),
                            rs.getDate("as_of").toLocalDate(),
                            rs.getBigDecimal("root_quantity"),
                            rs.getString("consumer_ref"), explosion,
                            rs.getString("content_hash"),
                            rs.getString("created_by"),
                            rs.getTimestamp("created_at").toInstant());
                    return new StoredSnapshot(snapshot, payload);
                }, tenantId, graphKey, snapshotId);
        return rows.stream().findFirst();
    }

    @Override
    public List<StoredSnapshot> listSnapshots(String tenantId,
                                              String graphKey,
                                              String consumerRef) {
        String sql = "select * from data_graph_snapshot "
                + "where tenant_id = ? and graph_key = ?"
                + (consumerRef == null ? ""
                        : " and consumer_ref = ?")
                + " order by created_at";
        Object[] args = consumerRef == null
                ? new Object[] { tenantId, graphKey }
                : new Object[] { tenantId, graphKey, consumerRef };
        return jdbc.query(sql, (rs, i) -> {
            String payload = rs.getString("payload_json");
            ExplosionResult explosion;
            try {
                explosion = objectMapper.readValue(payload,
                        ExplosionResult.class);
            } catch (Exception e) {
                throw new IllegalStateException(
                        "Snapshot payload hỏng", e);
            }
            GraphSnapshot snapshot = new GraphSnapshot(
                    rs.getString("id"), rs.getString("graph_key"),
                    rs.getString("root_node_key"),
                    rs.getDate("as_of").toLocalDate(),
                    rs.getBigDecimal("root_quantity"),
                    rs.getString("consumer_ref"), explosion,
                    rs.getString("content_hash"),
                    rs.getString("created_by"),
                    rs.getTimestamp("created_at").toInstant());
            return new StoredSnapshot(snapshot, payload);
        }, args);
    }

    private GraphVersion toVersion(java.sql.ResultSet rs,
                                   Map<String, List<GraphEdge>> edges)
            throws java.sql.SQLException {
        Timestamp published = rs.getTimestamp("published_at");
        Date to = rs.getDate("effective_to");
        return new GraphVersion(rs.getString("id"),
                rs.getString("graph_key"),
                rs.getString("parent_node_key"),
                rs.getInt("version_no"),
                VersionStatus.valueOf(rs.getString("status")),
                rs.getDate("effective_from").toLocalDate(),
                to == null ? null : to.toLocalDate(),
                List.copyOf(edges.getOrDefault(rs.getString("id"),
                        List.of())),
                rs.getString("content_hash"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant(),
                published == null ? null : published.toInstant());
    }

    private String writeJson(Map<String, String> attributes) {
        try {
            return objectMapper.writeValueAsString(
                    attributes == null ? Map.of() : attributes);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> readAttributes(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json,
                    new TypeReference<Map<String, String>>() {
                    });
        } catch (Exception e) {
            return Map.of();
        }
    }
}
