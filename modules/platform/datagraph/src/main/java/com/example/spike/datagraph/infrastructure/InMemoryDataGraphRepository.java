package com.example.spike.datagraph.infrastructure;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.application.DataGraphRepository;

/**
 * Repository thật trong bộ nhớ cho profile dev/H2 (không stub giả):
 * cùng semantics tenant/version với JDBC, nhưng không bền qua
 * restart. Production dùng profile postgres + Flyway V68.
 */
@Repository
@Profile("!postgres")
public class InMemoryDataGraphRepository
        implements DataGraphRepository {

    private final Map<String, GraphDef> graphs =
            new ConcurrentHashMap<>();
    private final Map<String, GraphNode> nodes =
            new ConcurrentHashMap<>();
    private final Map<String, GraphVersion> versions =
            new ConcurrentHashMap<>();
    private final Map<String, StoredSnapshot> snapshots =
            new ConcurrentHashMap<>();

    private static String key(String tenant, String graph) {
        return tenant + "\n" + graph;
    }

    @Override
    public void insertGraph(GraphDef def) {
        graphs.put(key(def.tenantId(), def.key()), def);
    }

    @Override
    public Optional<GraphDef> findGraph(String tenantId,
                                        String graphKey) {
        return Optional.ofNullable(graphs.get(key(tenantId, graphKey)));
    }

    @Override
    public List<GraphDef> listGraphs(String tenantId) {
        return graphs.values().stream()
                .filter(g -> g.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(GraphDef::key))
                .toList();
    }

    @Override
    public void upsertNode(String tenantId, GraphNode node) {
        nodes.put(key(tenantId, node.graphKey()) + "\n"
                + node.nodeKey(), node);
    }

    @Override
    public List<GraphNode> listNodes(String tenantId, String graphKey) {
        String prefix = key(tenantId, graphKey) + "\n";
        return nodes.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(Map.Entry::getValue)
                .sorted(Comparator.comparing(GraphNode::nodeKey))
                .toList();
    }

    @Override
    public void insertVersion(String tenantId, GraphVersion version) {
        versions.put(key(tenantId, version.graphKey()) + "\n"
                + version.id(), version);
    }

    @Override
    public void updateVersionStatus(String tenantId,
                                    GraphVersion version) {
        insertVersion(tenantId, version);
    }

    @Override
    public List<GraphVersion> listVersions(String tenantId,
                                           String graphKey) {
        String prefix = key(tenantId, graphKey) + "\n";
        List<GraphVersion> result = new ArrayList<>();
        versions.forEach((k, v) -> {
            if (k.startsWith(prefix)) {
                result.add(v);
            }
        });
        return result;
    }

    @Override
    public Optional<GraphVersion> findVersion(String tenantId,
                                              String graphKey,
                                              String versionId) {
        return Optional.ofNullable(versions.get(
                key(tenantId, graphKey) + "\n" + versionId));
    }

    @Override
    public void insertSnapshot(String tenantId,
                               GraphSnapshot snapshot,
                               String payloadJson) {
        snapshots.put(key(tenantId, snapshot.graphKey()) + "\n"
                + snapshot.id(),
                new StoredSnapshot(snapshot, payloadJson));
    }

    @Override
    public Optional<StoredSnapshot> findSnapshot(String tenantId,
                                                 String graphKey,
                                                 String snapshotId) {
        return Optional.ofNullable(snapshots.get(
                key(tenantId, graphKey) + "\n" + snapshotId));
    }

    @Override
    public List<StoredSnapshot> listSnapshots(String tenantId,
                                              String graphKey,
                                              String consumerRef) {
        String prefix = key(tenantId, graphKey) + "\n";
        return snapshots.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(Map.Entry::getValue)
                .filter(stored -> consumerRef == null
                        || consumerRef.equals(
                                stored.snapshot().consumerRef()))
                .sorted(Comparator.comparing(
                        stored -> stored.snapshot().createdAt()))
                .toList();
    }
}
